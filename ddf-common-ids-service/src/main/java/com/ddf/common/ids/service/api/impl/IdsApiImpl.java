package com.ddf.common.ids.service.api.impl;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.core.util.PreconditionUtil;
import com.ddf.common.ids.service.api.IdsApi;
import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.exception.IdsErrorCodeEnum;
import com.ddf.common.ids.service.exception.LengthZeroException;
import com.ddf.common.ids.service.exception.NoKeyException;
import com.ddf.common.ids.service.model.common.DecodeSnowflakeIdData;
import com.ddf.common.ids.service.model.common.IdsMultiData;
import com.ddf.common.ids.service.model.common.IdsMultiListData;
import com.ddf.common.ids.service.model.common.Result;
import com.ddf.common.ids.service.model.common.SegmentBufferView;
import com.ddf.common.ids.service.service.IDGen;
import com.ddf.common.ids.service.service.IdGenRegistry;
import com.ddf.common.ids.service.service.impl.segment.SegmentIDGenImpl;
import com.ddf.common.ids.service.service.impl.segment.model.LeafAlloc;
import com.ddf.common.ids.service.service.impl.segment.model.SegmentBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.lang.Nullable;

/**
 * 统一发号服务 API 实现：直接委托 {@link IdGenRegistry}（按 key 路由）与可选雪花 {@link IDGen}（删除透传浅壳 SnowflakeService）。
 *
 * @author Trump
 * @version 1.0
 */
public class IdsApiImpl implements IdsApi {

    /**
     * 单次批量取号上限，防止恶意超大批量请求造成内存与锁竞争风险
     */
    public static final int MAX_BATCH_SIZE = 10_000;

    private final IdsProperties idsProperties;
    @Nullable
    private final IDGen snowflakeIdGen;
    private final IdGenRegistry idGenRegistry;

    public IdsApiImpl(IdsProperties idsProperties, @Nullable IDGen snowflakeIdGen, IdGenRegistry idGenRegistry) {
        this.idsProperties = idsProperties;
        this.snowflakeIdGen = snowflakeIdGen;
        this.idGenRegistry = idGenRegistry;
    }

    @Override
    public String getSnowflakeId() {
        return get(requireSnowflake().get(null));
    }

    @Override
    public List<String> getSnowflakeIds(Integer number) {
        IDGen snowflake = requireSnowflake();
        int count = requireValidNumber(number);
        return snowflake.list(null, count).getIdList();
    }

    @Override
    public String getSegmentId(String key) {
        checkSegment();
        if (key == null || key.isEmpty()) {
            throw new NoKeyException();
        }
        return get(idGenRegistry.get(key));
    }

    @Override
    public List<String> getSegmentIds(String key, Integer number) {
        checkSegment();
        if (key == null || key.isEmpty()) {
            throw new NoKeyException();
        }
        int count = requireValidNumber(number);
        return idGenRegistry.list(key, count).getIdList();
    }

    @Override
    public IdsMultiData getMultiId(String key) {
        checkSegment();
        if (key == null || key.isEmpty()) {
            throw new NoKeyException();
        }
        IDGen snowflake = requireSnowflake();
        return new IdsMultiData()
                .setSequenceId(get(idGenRegistry.get(key)))
                .setSnowflakeId(get(snowflake.get(null)));
    }

    @Override
    public IdsMultiListData getMultiIds(String key, Integer number) {
        checkSegment();
        if (key == null || key.isEmpty()) {
            throw new NoKeyException();
        }
        IDGen snowflake = requireSnowflake();
        int count = requireValidNumber(number);
        return new IdsMultiListData()
                .setSequenceIds(idGenRegistry.list(key, count).getIdList())
                .setSnowflakeIds(snowflake.list(null, count).getIdList());
    }

    @Override
    public Map<String, SegmentBufferView> getSegmentCache() {
        checkSegment();
        SegmentIDGenImpl segment = idGenRegistry.find(SegmentIDGenImpl.class);
        if (segment == null) {
            throw new IllegalStateException("号段模式 IDGen 未注册");
        }
        Map<String, SegmentBufferView> data = new HashMap<>(32);
        Map<String, SegmentBuffer> cache = segment.getCache();
        for (Map.Entry<String, SegmentBuffer> entry : cache.entrySet()) {
            SegmentBufferView sv = new SegmentBufferView();
            SegmentBuffer buffer = entry.getValue();
            sv.setInitOk(buffer.isInitOk());
            sv.setKey(buffer.getKey());
            sv.setPos(buffer.getCurrentPos());
            sv.setNextReady(buffer.isNextReady());
            sv.setMax0(buffer.getSegments()[0].getMax());
            sv.setValue0(buffer.getSegments()[0].getValue().get());
            sv.setStep0(buffer.getSegments()[0].getStep());
            sv.setMax1(buffer.getSegments()[1].getMax());
            sv.setValue1(buffer.getSegments()[1].getValue().get());
            sv.setStep1(buffer.getSegments()[1].getStep());
            data.put(entry.getKey(), sv);
        }
        return data;
    }

    @Override
    public List<LeafAlloc> getDb() {
        checkSegment();
        SegmentIDGenImpl segment = idGenRegistry.find(SegmentIDGenImpl.class);
        if (segment == null) {
            throw new IllegalStateException("号段模式 IDGen 未注册");
        }
        return segment.getAllLeafAllocs();
    }

    @Override
    public DecodeSnowflakeIdData decodeSnowflakeId(String snowflakeIdStr) {
        Objects.requireNonNull(idsProperties, "idsProperties");
        Long beginTimestamp = Objects.requireNonNull(idsProperties.getBeginTimestamp(), "ids.beginTimestamp 不能为空");
        DecodeSnowflakeIdData data = new DecodeSnowflakeIdData();
        long snowflakeId = Long.parseLong(snowflakeIdStr);
        long originTimestamp = (snowflakeId >> 22) + beginTimestamp;
        data.setOriginTimestamp(originTimestamp);
        data.setWorkerId((snowflakeId >> 12) ^ (snowflakeId >> 22 << 10));
        data.setSequence(snowflakeId ^ (snowflakeId >> 12 << 12));
        return data;
    }

    private IDGen requireSnowflake() {
        PreconditionUtil.checkArgument(Objects.nonNull(snowflakeIdGen), IdsErrorCodeEnum.SNOWFLAKE_IS_DISABLED);
        return snowflakeIdGen;
    }

    private String get(Result result) {
        return result.getId();
    }

    private int requireValidNumber(Integer number) {
        if (number == null || number <= 0) {
            throw new LengthZeroException();
        }
        if (number > MAX_BATCH_SIZE) {
            throw new BusinessException(IdsErrorCodeEnum.BATCH_NUMBER_IS_VALID);
        }
        return number;
    }

    private void checkSegment() {
        PreconditionUtil.checkArgument(Objects.nonNull(idGenRegistry) && idGenRegistry.hasKeyBasedGen(),
                IdsErrorCodeEnum.SEGMENT_IS_DISABLED);
    }
}
