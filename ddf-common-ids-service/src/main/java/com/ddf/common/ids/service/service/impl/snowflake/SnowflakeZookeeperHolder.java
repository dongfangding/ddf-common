package com.ddf.common.ids.service.service.impl.snowflake;

import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.exception.CheckLastTimeException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.Maps;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.apache.commons.io.FileUtils;
import org.apache.curator.RetryPolicy;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.ExponentialBackoffRetry;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.data.Stat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 雪花算法 ZooKeeper 节点持有者：负责注册/复用持久顺序节点获取 {@code workerID}、
 * 定时上报本机时间防止时钟回拨，以及读写本地 {@code workerID.properties} 灾备缓存。
 *
 * @author Snowball
 * @version 1.0
 */
@Data
public class SnowflakeZookeeperHolder {
    private static final Logger LOGGER = LoggerFactory.getLogger(SnowflakeZookeeperHolder.class);
    private String zk_AddressNode = null;//保存自身的key  ip:port-000000001
    private String listenAddress = null;//保存自身的key ip:port
    private int workerID;
    private final String PREFIX_ZK_PATH;
    private final String PROP_PATH;
    private final String PATH_FOREVER;//保存所有数据持久的节点
    private String ip;
    private String port;
    private String connectionString;
    private long lastUpdateTime;
    private final IdsProperties idsProperties;
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private volatile CuratorFramework curator;
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private volatile ScheduledExecutorService uploadScheduler;

    public SnowflakeZookeeperHolder(String ip, IdsProperties idsProperties) {
        this.idsProperties = idsProperties;
        this.ip = ip;
        this.port = String.valueOf(idsProperties.getPort());
        this.listenAddress = ip + ":" + port;
        this.connectionString = idsProperties.getZkAddress();
        this.PREFIX_ZK_PATH = "/snowflake/" + idsProperties.getName();
        String safeName = sanitizeFileName(idsProperties.getName());
        this.PROP_PATH = System.getProperty("java.io.tmpdir") + File.separator + safeName + File.separator + "leafconf"
                + File.separator + "{port}" + File.separator + "workerID.properties";
        this.PATH_FOREVER = PREFIX_ZK_PATH + "/forever";
    }

    static String sanitizeFileName(String name) {
        if (name == null || name.isBlank()) {
            return "default";
        }
        String sanitized = name.replaceAll("[^a-zA-Z0-9._-]", "_");
        while (sanitized.contains("..")) {
            sanitized = sanitized.replace("..", "_");
        }
        sanitized = sanitized.replaceAll("^[._-]+|[._-]+$", "");
        return sanitized.isEmpty() ? "default" : sanitized;
    }

    /**
     * 连接 ZooKeeper 注册或恢复当前实例对应的 {@code workerID} 并启动定时时钟上报任务；
     * 若 ZK 不可达则按需回退读取本地缓存的 {@code workerID.properties}。
     *
     * @return 初始化成功返回 {@code true}，失败返回 {@code false}
     */
    public synchronized boolean init() {
        try {
            CuratorFramework curator = createWithOptions(connectionString, new ExponentialBackoffRetry(1000, 3), 10000,
                    30000);
            this.curator = curator;
            curator.start();
            Stat stat = curator.checkExists().forPath(PATH_FOREVER);
            if (stat == null) {
                //不存在根节点,机器第一次启动,创建/snowflake/ip:port-000000000,并上传数据
                zk_AddressNode = createNode(curator);
                //worker id 默认是0
                updateLocalWorkerID(workerID);
                //定时上报本机时间给forever节点
                ScheduledUploadData(curator, zk_AddressNode);
                return true;
            } else {
                Map<String, Integer> nodeMap = Maps.newHashMap();//ip:port->00001
                Map<String, String> realNode = Maps.newHashMap();//ip:port->(ipport-000001)
                //存在根节点,先检查是否有属于自己的根节点
                List<String> keys = curator.getChildren().forPath(PATH_FOREVER);
                for (String key : keys) {
                    String[] nodeKey = key.split("-");
                    realNode.put(nodeKey[0], key);
                    nodeMap.put(nodeKey[0], Integer.parseInt(nodeKey[1]));
                }
                Integer workerid = nodeMap.get(listenAddress);
                if (workerid != null) {
                    //有自己的节点,zk_AddressNode=ip:port
                    zk_AddressNode = PATH_FOREVER + "/" + realNode.get(listenAddress);
                    workerID = workerid;//启动worder时使用会使用
                    if (!checkInitTimeStamp(curator, zk_AddressNode)) {
                        throw new CheckLastTimeException(
                                "init timestamp check error,forever node timestamp gt this node time");
                    }
                    //准备创建临时节点
                    doService(curator);
                    updateLocalWorkerID(workerID);
                    LOGGER.info(
                            "[Old NODE]find forever node have this endpoint ip-{} port-{} workid-{} childnode and start SUCCESS",
                            ip, port, workerID);
                } else {
                    //表示新启动的节点,创建持久节点 ,不用check时间
                    String newNode = createNode(curator);
                    zk_AddressNode = newNode;
                    String[] nodeKey = newNode.split("-");
                    workerID = Integer.parseInt(nodeKey[1]);
                    doService(curator);
                    updateLocalWorkerID(workerID);
                    LOGGER.info(
                            "[New NODE]can not find node on forever node that endpoint ip-{} port-{} workid-{},create own node on forever node and start SUCCESS ",
                            ip, port, workerID);
                }
            }
        } catch (Exception e) {
            LOGGER.error("Start node ERROR", e);
            destroy();
            return false;
        }
        return true;
    }

    /**
     * 安全关闭定时上报线程池与 Curator 客户端，防止容器销毁时线程和连接泄漏。
     */
    public synchronized void destroy() {
        if (uploadScheduler != null) {
            try {
                uploadScheduler.shutdownNow();
            } catch (Exception e) {
                LOGGER.warn("Shutdown snowflake upload scheduler error", e);
            } finally {
                uploadScheduler = null;
            }
        }
        if (curator != null) {
            try {
                curator.close();
            } catch (Exception e) {
                LOGGER.warn("Close snowflake CuratorFramework error", e);
            } finally {
                curator = null;
            }
        }
    }

    /**
     * @param curator 参数
     */
    private void doService(CuratorFramework curator) {
        ScheduledUploadData(curator, zk_AddressNode);// /snowflake_forever/ip:port-000000001
    }

    /**
     * @param curator 参数
     * @param zk_AddressNode 参数
     */
    private void ScheduledUploadData(final CuratorFramework curator, final String zk_AddressNode) {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            /**
             * @param r 参数
             */
            @Override
            public Thread newThread(Runnable r) {
                Thread thread = new Thread(r, "schedule-upload-time");
                thread.setDaemon(true);
                return thread;
            }
        });
        this.uploadScheduler = scheduler;
        scheduler.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                updateNewData(curator, zk_AddressNode);
            }
        }, 1L, 3L, TimeUnit.SECONDS);//每3s上报数据

    }

    /**
     * @param curator 参数
     * @param zk_AddressNode 参数
     */
    private boolean checkInitTimeStamp(CuratorFramework curator, String zk_AddressNode) throws Exception {
        byte[] bytes = curator.getData().forPath(zk_AddressNode);
        Endpoint endPoint = deBuildData(new String(bytes, StandardCharsets.UTF_8));
        //该节点的时间不能小于最后一次上报的时间
        return !(endPoint.getTimestamp() > System.currentTimeMillis());
    }

    /**
     * 创建持久顺序节点 ,并把节点数据放入 value
     *
     * @param curator curator参数
     */
    private String createNode(CuratorFramework curator) throws Exception {
        try {
            return curator.create().creatingParentsIfNeeded().withMode(CreateMode.PERSISTENT_SEQUENTIAL).forPath(
                    PATH_FOREVER + "/" + listenAddress + "-", buildData().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            LOGGER.error("create node error msg {} ", e.getMessage());
            throw e;
        }
    }

    /**
     * @param curator 参数
     * @param path 参数
     */
    private void updateNewData(CuratorFramework curator, String path) {
        try {
            if (System.currentTimeMillis() < lastUpdateTime) {
                return;
            }
            curator.setData().forPath(path, buildData().getBytes(StandardCharsets.UTF_8));
            lastUpdateTime = System.currentTimeMillis();
        } catch (Exception e) {
            LOGGER.info("update init data error path is {} error is {}", path, e);
        }
    }

    /**
     * 构建需要上传的数据
     */
    private String buildData() throws JsonProcessingException {
        Endpoint endpoint = new Endpoint(ip, port, System.currentTimeMillis());
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(endpoint);
        return json;
    }

    /**
     * @param json JSON 字符串
     */
    private Endpoint deBuildData(String json) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        Endpoint endpoint = mapper.readValue(json, Endpoint.class);
        return endpoint;
    }

    /**
     * 在节点文件系统上缓存一个workid值,zk失效,机器重启时保证能够正常启动
     *
     * @param workerID 工作节点 ID
     */
    void updateLocalWorkerID(int workerID) {
        File leafConfFile = new File(PROP_PATH.replace("{port}", port));
        try {
            File parent = leafConfFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
                LOGGER.warn("create parent dir error: {}", parent.getAbsolutePath());
                return;
            }
            FileUtils.writeStringToFile(leafConfFile, "workerID=" + workerID, StandardCharsets.UTF_8, false);
            LOGGER.info("update local file cache workerID is {}", workerID);
        } catch (IOException e) {
            LOGGER.warn("update workerID conf file error", e);
        }
    }

    /**
     * @param connectionString 参数
     * @param retryPolicy 参数
     * @param connectionTimeoutMs 参数
     * @param sessionTimeoutMs 参数
     */
    protected CuratorFramework createWithOptions(String connectionString, RetryPolicy retryPolicy,
            int connectionTimeoutMs, int sessionTimeoutMs) {
        return CuratorFrameworkFactory.builder()
                .connectString(connectionString)
                .retryPolicy(retryPolicy)
                .connectionTimeoutMs(connectionTimeoutMs)
                .sessionTimeoutMs(sessionTimeoutMs)
                .build();
    }

    /**
     * 上报数据结构
     */
    @Data
    static class Endpoint {
        private String ip;
        private String port;
        private long timestamp;

        public Endpoint() {
        }

        /**
         * @param ip 参数
         * @param port 参数
         * @param timestamp 参数
         */
        public Endpoint(String ip, String port, long timestamp) {
            this.ip = ip;
            this.port = port;
            this.timestamp = timestamp;
        }
    }
}
