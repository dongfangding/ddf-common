package com.ddf.common.ids.service.service.impl.segment;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.exception.IdsErrorCodeEnum;
import com.ddf.common.ids.service.model.common.Result;
import com.ddf.common.ids.service.model.common.ResultList;
import com.ddf.common.ids.service.model.common.Status;
import com.ddf.common.ids.service.service.IDGen;
import com.ddf.common.ids.service.service.impl.segment.dao.IDAllocDao;
import com.ddf.common.ids.service.service.impl.segment.model.LeafAlloc;
import com.ddf.common.ids.service.service.impl.segment.model.Segment;
import com.ddf.common.ids.service.service.impl.segment.model.SegmentBuffer;
import com.google.common.collect.Lists;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

/**
 * 号段模式实现（构造期零 DB/线程副作用，生命周期交由 Spring init/destroy 管理）。
 */
public class SegmentIDGenImpl implements IDGen, DisposableBean {
    private static final Logger logger = LoggerFactory.getLogger(SegmentIDGenImpl.class);

    /**
     * IDCache未初始化成功时的异常码
     */
    public static final String EXCEPTION_ID_IDCACHE_INIT_FALSE = "-1";
    /**
     * key不存在时的异常码
     */
    public static final String EXCEPTION_ID_KEY_NOT_EXISTS = "-2";
    /**
     * SegmentBuffer中的两个Segment均未从DB中装载时的异常码
     */
    public static final String EXCEPTION_ID_TWO_SEGMENTS_ARE_NULL = "-3";
    /**
     * 批量取id长度为0时的异常码
     */
    public static final String EXCEPTION_ID_LENGTH_NULL = "-4";
    /**
     * 号段模式未开启时的异常码
     */
    public static final String EXCEPTION_ID_DISABLED = "-5";

    /**
     * 最大步长不超过100,0000
     */
    private static final int MAX_STEP = 1000000;
    /**
     * 一个Segment维持时间为15分钟
     */
    private static final long SEGMENT_DURATION = 15 * 60 * 1000L;
    /**
     * 段更新线程池最大线程数，避免无界线程创建耗尽资源
     */
    private static final int MAX_UPDATE_THREADS = 10;
    /**
     * 段更新线程池有界等待队列容量，避免 SynchronousQueue 直接拒绝导致预取失败
     */
    private static final int MAX_UPDATE_QUEUE_SIZE = 64;
    private final ExecutorService service;
    private volatile ScheduledExecutorService cacheRefreshScheduler;
    private volatile boolean initOK = false;
    private volatile boolean destroyed = false;
    private Map<String, SegmentBuffer> cache = new ConcurrentHashMap<String, SegmentBuffer>();
    private IDAllocDao dao;
    private final IdsProperties idsProperties;

    public SegmentIDGenImpl(IDAllocDao dao, IdsProperties idsProperties) {
        this(dao, idsProperties, new ThreadPoolExecutor(5, MAX_UPDATE_THREADS, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(MAX_UPDATE_QUEUE_SIZE), new UpdateThreadFactory()));
    }

    SegmentIDGenImpl(IDAllocDao dao, IdsProperties idsProperties, ExecutorService updateExecutor) {
        this.dao = dao;
        this.idsProperties = idsProperties;
        this.service = Objects.requireNonNull(updateExecutor, "updateExecutor");
    }

    @Override
    public boolean supports(String key) {
        return idsProperties.isSegmentEnable() && initOK && key != null && cache.containsKey(key);
    }

    public static class UpdateThreadFactory implements ThreadFactory {

        private static int threadInitNumber = 0;

        private static synchronized int nextThreadNum() {
            return threadInitNumber++;
        }

        /**
         * @param r 参数
         */
        @Override
        public Thread newThread(Runnable r) {
            return new Thread(r, "Thread-Segment-Update-" + nextThreadNum());
        }
    }

    @Override
    public boolean init() {
        return init(true);
    }

    /**
     * 初始化号段缓存，可显式关闭定时刷新线程以支持纯内存单元测试；具备幂等保护，避免重复创建定时线程池。
     */
    public synchronized boolean init(boolean enableScheduledRefresh) {
        if (destroyed) {
            throw new IllegalStateException("SegmentIDGenImpl has already been destroyed");
        }
        if (initOK) {
            return true;
        }
        logger.info("Init ...");
        updateCacheFromDb(true);
        initOK = true;
        if (enableScheduledRefresh) {
            updateCacheFromDbAtEveryMinute();
        }
        return initOK;
    }

    private void updateCacheFromDbAtEveryMinute() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r);
            t.setName("check-idCache-thread");
            t.setDaemon(true);
            return t;
        });
        this.cacheRefreshScheduler = scheduler;
        scheduler.scheduleWithFixedDelay(() -> updateCacheFromDb(false), 60, 60, TimeUnit.SECONDS);
    }

    @Override
    public synchronized void destroy() {
        destroyed = true;
        initOK = false;
        if (cacheRefreshScheduler != null) {
            cacheRefreshScheduler.shutdownNow();
            cacheRefreshScheduler = null;
        }
        service.shutdownNow();
    }

    private void updateCacheFromDb(boolean failFast) {
        logger.info("update cache from db");
        try {
            List<String> dbTags = dao.getAllTags();
            if (dbTags == null || dbTags.isEmpty()) {
                return;
            }
            List<String> cacheTags = new ArrayList<>(cache.keySet());
            Set<String> insertTagsSet = new HashSet<>(dbTags);
            Set<String> removeTagsSet = new HashSet<>(cacheTags);
            //db中新加的tags灌进cache
            for (int i = 0; i < cacheTags.size(); i++) {
                String tmp = cacheTags.get(i);
                if (insertTagsSet.contains(tmp)) {
                    insertTagsSet.remove(tmp);
                }
            }
            for (String tag : insertTagsSet) {
                SegmentBuffer buffer = new SegmentBuffer();
                buffer.setKey(tag);
                Segment segment = buffer.getCurrent();
                segment.setValue(new AtomicLong(0));
                segment.setMax(0);
                segment.setStep(0);
                segment.setFillLength(0);
                cache.put(tag, buffer);
                logger.info("Add tag {} from db to IdCache, SegmentBuffer {}", tag, buffer);
            }
            //cache中已失效的tags从cache删除
            for (int i = 0; i < dbTags.size(); i++) {
                String tmp = dbTags.get(i);
                if (removeTagsSet.contains(tmp)) {
                    removeTagsSet.remove(tmp);
                }
            }
            for (String tag : removeTagsSet) {
                cache.remove(tag);
                logger.info("Remove tag {} from IdCache", tag);
            }
        } catch (RuntimeException e) {
            logger.warn("update cache from db exception", e);
            if (failFast) {
                throw e;
            }
        } catch (Exception e) {
            logger.warn("update cache from db exception", e);
            if (failFast) {
                throw new IllegalStateException("Initial updateCacheFromDb failed", e);
            }
        }
    }


    /**
     * 获取id
     *
     * @param key 目标键
     */
    @Override
    public Result get(final String key) {
        if (!idsProperties.isSegmentEnable()) {
            throw new BusinessException(IdsErrorCodeEnum.SEGMENT_IS_DISABLED);
        }
        if (!initOK) {
            throw new BusinessException(IdsErrorCodeEnum.ID_CACHE_INIT_FALSE);
        }
        SegmentBuffer buffer = key == null ? null : cache.get(key);
        if (buffer == null) {
            throw new BusinessException(IdsErrorCodeEnum.KEY_NOT_EXISTS);
        }
        if (!buffer.isInitOk()) {
            /**
             * @param buffer 参数
             */
            synchronized (buffer) {
                if (!buffer.isInitOk()) {
                    try {
                        updateSegmentFromDb(key, buffer.getCurrent());
                        logger.info("Init buffer. Update leafkey {} {} from db", key, buffer.getCurrent());
                        buffer.setInitOk(true);
                    } catch (Exception e) {
                        logger.warn("Init buffer {} exception", buffer.getCurrent(), e);
                    }
                }
            }
        }
        return getIdFromSegmentBuffer(buffer);
    }


    /**
     * 批量获取ids
     *
     * @param key 目标键
     * @param number 数值
     */
    @Override
    public ResultList list(String key, int number) {
        if (0 >= number) {
            throw new BusinessException(IdsErrorCodeEnum.BATCH_NUMBER_IS_VALID);
        }
        ResultList resultList = new ResultList();
        resultList.setStatus(Status.SUCCESS);
        resultList.setIdList(Lists.newArrayList());
        for (int i = 0; i < number; i++) {
            resultList.getIdList().add(get(key).getId());
        }
        return resultList;
    }

    /**
     * @param key 目标键
     * @param segment 参数
     */
    public void updateSegmentFromDb(String key, Segment segment) {
        SegmentBuffer buffer = segment.getBuffer();
        LeafAlloc leafAlloc;
        if (!buffer.isInitOk()) {
            leafAlloc = dao.updateMaxIdAndGetLeafAlloc(key);
            buffer.setStep(leafAlloc.getStep());
            buffer.setFillLength(leafAlloc.getFillLength());
            // leafAlloc中的step为DB中的step
            buffer.setMinStep(leafAlloc.getStep());
        } else if (buffer.getUpdateTimestamp() == 0) {
            leafAlloc = dao.updateMaxIdAndGetLeafAlloc(key);
            buffer.setUpdateTimestamp(System.currentTimeMillis());
            buffer.setStep(leafAlloc.getStep());
            buffer.setFillLength(leafAlloc.getFillLength());
            // leafAlloc中的step为DB中的step
            buffer.setMinStep(leafAlloc.getStep());
        } else {
            long duration = System.currentTimeMillis() - buffer.getUpdateTimestamp();
            int nextStep = buffer.getStep();
            if (duration < SEGMENT_DURATION) {
                if (nextStep * 2 > MAX_STEP) {
                    //do nothing
                } else {
                    nextStep = nextStep * 2;
                }
            } else if (duration < SEGMENT_DURATION * 2) {
                //do nothing with nextStep
            } else {
                nextStep = nextStep / 2 >= buffer.getMinStep() ? nextStep / 2 : nextStep;
            }
            logger.info("leafKey[{}], step[{}], duration[{}mins], nextStep[{}]", key, buffer.getStep(),
                    "%.2f".formatted(((double) duration / (1000 * 60))), nextStep);
            LeafAlloc temp = new LeafAlloc();
            temp.setKey(key);
            temp.setStep(nextStep);
            leafAlloc = dao.updateMaxIdByCustomStepAndGetLeafAlloc(temp);
            buffer.setUpdateTimestamp(System.currentTimeMillis());
            buffer.setFillLength(leafAlloc.getFillLength());
            buffer.setStep(nextStep);
            // leafAlloc的step为DB中的step
            buffer.setMinStep(leafAlloc.getStep());
        }
        // must set value before set max
        long value = leafAlloc.getMaxId() - buffer.getStep();
        segment.getValue().set(value);
        segment.setMax(leafAlloc.getMaxId());
        segment.setStep(buffer.getStep());
        segment.setFillLength(buffer.getFillLength());
    }

    /**
     * @param buffer 参数
     */
    public Result getIdFromSegmentBuffer(final SegmentBuffer buffer) {
        while (true) {
            buffer.rLock().lock();
            try {
                final Segment segment = buffer.getCurrent();
                if (!buffer.isNextReady() && (segment.getIdle() < 0.9 * segment.getStep()) && buffer.getThreadRunning()
                        .compareAndSet(false, true)) {
                    try {
                        service.execute(() -> {
                            Segment next = buffer.getSegments()[buffer.nextPos()];
                            boolean updateOk = false;
                            try {
                                updateSegmentFromDb(buffer.getKey(), next);
                                updateOk = true;
                                logger.info("update segment {} from db {}", buffer.getKey(), next);
                            } catch (Exception e) {
                                logger.warn(buffer.getKey() + " updateSegmentFromDb exception", e);
                            } finally {
                                if (updateOk) {
                                    buffer.wLock().lock();
                                    try {
                                        buffer.setNextReady(true);
                                        buffer.getThreadRunning().set(false);
                                    } finally {
                                        buffer.wLock().unlock();
                                    }
                                } else {
                                    buffer.getThreadRunning().set(false);
                                }
                            }
                        });
                    } catch (RuntimeException e) {
                        buffer.getThreadRunning().set(false);
                        throw e;
                    }
                }
                long value = segment.getValue().getAndIncrement();
                if (value < segment.getMax()) {
                    return new Result(fillValue(value, segment), Status.SUCCESS);
                }
            } finally {
                buffer.rLock().unlock();
            }
            waitAndSleep(buffer);
            buffer.wLock().lock();
            try {
                final Segment segment = buffer.getCurrent();
                long value = segment.getValue().getAndIncrement();
                if (value < segment.getMax()) {
                    return new Result(fillValue(value, segment), Status.SUCCESS);
                }
                if (buffer.isNextReady()) {
                    buffer.switchPos();
                    buffer.setNextReady(false);
                } else {
                    logger.error("Both two segments in {} are not ready!", buffer);
                    throw new BusinessException(IdsErrorCodeEnum.TWO_SEGMENTS_ARE_NULL);
                }
            } finally {
                buffer.wLock().unlock();
            }
        }
    }

    /**
     * @param buffer 参数
     */
    private void waitAndSleep(SegmentBuffer buffer) {
        int roll = 0;
        while (buffer.getThreadRunning().get()) {
            roll += 1;
            if (roll > 10000) {
                try {
                    TimeUnit.MILLISECONDS.sleep(10);
                    break;
                } catch (InterruptedException e) {
                    logger.warn("Thread {} Interrupted", Thread.currentThread().getName());
                    break;
                }
            }
        }
    }

    /**
     * 填充对其value位数
     *
     * @param value 参数值
     * @param segment segment参数
     */
    private String fillValue(long value, Segment segment) {
        String strValue = value + "";
        if (strValue.length() >= segment.getFillLength()) {
            return strValue;
        }
        return StringUtils.leftPad(strValue, segment.getFillLength(), "0");
    }

    public List<LeafAlloc> getAllLeafAllocs() {
        return dao.getAllLeafAllocs();
    }

    public Map<String, SegmentBuffer> getCache() {
        return cache;
    }

    public IDAllocDao getDao() {
        return dao;
    }

    /**
     * @param dao 参数
     */
    public void setDao(IDAllocDao dao) {
        this.dao = dao;
    }
}
