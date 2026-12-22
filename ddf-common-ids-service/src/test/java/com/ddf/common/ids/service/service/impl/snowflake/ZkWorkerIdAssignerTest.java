package com.ddf.common.ids.service.service.impl.snowflake;

import com.ddf.common.ids.service.config.properties.IdsProperties;
import java.io.File;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.apache.commons.io.FileUtils;
import org.apache.curator.RetryPolicy;
import org.apache.curator.framework.CuratorFramework;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ZkWorkerIdAssigner} 与 {@link SnowflakeZookeeperHolder} 生命周期释放测试（纯内存，无外部 ZK 依赖）。
 */
class ZkWorkerIdAssignerTest {

    @Test
    void assignerShouldTrackHoldersDestroyAllOnShutdownAndCleanupFailedInit() {
        SnowflakeZookeeperHolder successHolder = mock(SnowflakeZookeeperHolder.class);
        when(successHolder.init()).thenReturn(true);
        when(successHolder.getWorkerID()).thenReturn(12);

        SnowflakeZookeeperHolder failedHolder = mock(SnowflakeZookeeperHolder.class);
        when(failedHolder.init()).thenReturn(false);

        Queue<SnowflakeZookeeperHolder> queue = new ArrayDeque<>();
        queue.add(successHolder);
        queue.add(failedHolder);

        IdsProperties props = new IdsProperties();
        ZkWorkerIdAssigner assigner = new ZkWorkerIdAssigner(props) {
            @Override
            protected SnowflakeZookeeperHolder createHolder(String ip, IdsProperties idsProperties) {
                return queue.remove();
            }
        };

        assertThat(assigner.assignWorkerId()).isEqualTo(12L);
        assertThatThrownBy(assigner::assignWorkerId)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ZK workerId initialization failed");
        verify(failedHolder, times(1)).destroy();

        assigner.destroy();
        assigner.destroy();
        verify(successHolder, times(1)).destroy();
    }

    @Test
    void holderDestroyShouldCloseCuratorAndShutdownUploadSchedulerIdempotently() {
        IdsProperties props = new IdsProperties();
        SnowflakeZookeeperHolder holder = new SnowflakeZookeeperHolder("127.0.0.1", props);
        CuratorFramework curator = mock(CuratorFramework.class);
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        holder.setCurator(curator);
        holder.setUploadScheduler(scheduler);

        holder.destroy();
        holder.destroy();

        verify(curator, times(1)).close();
        assertThat(scheduler.isShutdown()).isTrue();
        assertThat(holder.getCurator()).isNull();
        assertThat(holder.getUploadScheduler()).isNull();
    }

    @Test
    void holderInitFailureShouldCloseStartedCurator() {
        CuratorFramework curator = mock(CuratorFramework.class);
        doThrow(new RuntimeException("zk unavailable")).when(curator).start();

        IdsProperties props = new IdsProperties();
        props.setZkAddress("127.0.0.1:2181");
        SnowflakeZookeeperHolder holder = new SnowflakeZookeeperHolder("127.0.0.1", props) {
            @Override
            protected CuratorFramework createWithOptions(String connectionString, RetryPolicy retryPolicy,
                    int connectionTimeoutMs, int sessionTimeoutMs) {
                return curator;
            }
        };

        assertThat(holder.init()).isFalse();
        verify(curator, times(1)).close();
        assertThat(holder.getCurator()).isNull();
    }

    @Test
    void holderInitShouldBeSynchronizedAndLocalWorkerIdCacheShouldSanitizeNameAndHandleExistingParentDir() throws Exception {
        assertThat(Modifier.isSynchronized(SnowflakeZookeeperHolder.class.getMethod("init").getModifiers())).isTrue();

        // 文件名清洗应消除路径穿越与非法字符
        assertThat(SnowflakeZookeeperHolder.sanitizeFileName("../evil/../../name:1"))
                .doesNotContain("..")
                .doesNotContain("/")
                .doesNotContain("\\")
                .doesNotContain(":");
        assertThat(SnowflakeZookeeperHolder.sanitizeFileName("...")).isEqualTo("default");
        assertThat(SnowflakeZookeeperHolder.sanitizeFileName("customizer.infra.ids"))
                .isEqualTo("customizer.infra.ids");

        String uniqueName = "ids-test-" + UUID.randomUUID();
        IdsProperties props = new IdsProperties();
        props.setName(uniqueName);
        props.setPort(19876);
        SnowflakeZookeeperHolder holder = new SnowflakeZookeeperHolder("127.0.0.1", props);
        File confFile = new File(holder.getPROP_PATH().replace("{port}", String.valueOf(props.getPort())));
        File rootTmpDir = new File(System.getProperty("java.io.tmpdir"), uniqueName);
        try {
            // 首次写入（父目录不存在）
            holder.updateLocalWorkerID(7);
            assertThat(confFile).exists();
            assertThat(Files.readString(confFile.toPath(), StandardCharsets.UTF_8)).isEqualTo("workerID=7");

            // 删除文件但保留父目录后再次写入：父目录已存在时仍应正常创建并写入文件
            assertThat(confFile.delete()).isTrue();
            assertThat(confFile.getParentFile()).exists();
            holder.updateLocalWorkerID(9);
            assertThat(confFile).exists();
            assertThat(Files.readString(confFile.toPath(), StandardCharsets.UTF_8)).isEqualTo("workerID=9");
        } finally {
            FileUtils.deleteQuietly(rootTmpDir);
        }
    }
}
