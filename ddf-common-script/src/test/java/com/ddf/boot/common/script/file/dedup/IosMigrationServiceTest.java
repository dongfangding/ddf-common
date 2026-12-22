package com.ddf.boot.common.script.file.dedup;

import com.ddf.boot.common.script.file.dedup.IosMigrationService.CopyResult;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.DeleteResult;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.FileType;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.IosMigrationFile;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.IosMigrationPlan;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.MigrationEntry;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.MonthlyStat;
import com.ddf.boot.common.script.file.dedup.ui.IosMigrationPanel;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link IosMigrationService} 扫描排除目录边界行为测试。
 */
class IosMigrationServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void scanShouldNotFilterSourceFilesWhenExcludeRootIsParentOrSameDir() throws IOException {
        Path sourceDir = Files.createDirectories(tempDir.resolve("photos"));
        Path img = Files.writeString(sourceDir.resolve("IMG_001.jpg"), "image-bytes");
        Path vid = Files.writeString(sourceDir.resolve("VID_001.mov"), "video-bytes");

        IosMigrationService service = new IosMigrationService();

        // 目标目录为源目录父目录时不得误过滤源文件
        IosMigrationPlan parentPlan = service.scan(sourceDir, null, null, true, true, tempDir, p -> {
        });
        assertEquals(2, parentPlan.fileCount());
        assertTrue(parentPlan.files().stream().anyMatch(f -> f.source().equals(img)));
        assertTrue(parentPlan.files().stream().anyMatch(f -> f.source().equals(vid)));

        // 目标目录与源目录相同时不得误过滤源文件
        IosMigrationPlan samePlan = service.scan(sourceDir, null, null, true, true, sourceDir, p -> {
        });
        assertEquals(2, samePlan.fileCount());
    }

    @Test
    void scanShouldExcludeSubdirectoryWhenExcludeRootIsInsideSourceDir() throws IOException {
        Path sourceDir = Files.createDirectories(tempDir.resolve("photos"));
        Path kept = Files.writeString(sourceDir.resolve("IMG_KEEP.jpg"), "keep");
        Path subTarget = Files.createDirectories(sourceDir.resolve("exported"));
        Files.writeString(subTarget.resolve("IMG_SKIP.jpg"), "skip");

        IosMigrationService service = new IosMigrationService();
        IosMigrationPlan plan = service.scan(sourceDir, null, null, true, true, subTarget, p -> {
        });

        assertEquals(1, plan.fileCount());
        assertEquals(kept, plan.files().get(0).source());
    }

    @Test
    void copyShouldRejectWhenTargetRootEqualsSourceDir() throws IOException {
        Path sourceDir = Files.createDirectories(tempDir.resolve("photos"));
        Files.writeString(sourceDir.resolve("IMG_001.jpg"), "image-bytes");

        IosMigrationService service = new IosMigrationService();
        IosMigrationPlan plan = service.scan(sourceDir, null, null, true, true, null, p -> {
        });

        IllegalArgumentException directEx = assertThrows(IllegalArgumentException.class,
                () -> service.copy(plan, sourceDir, p -> {
                }));
        assertEquals("目标目录不能与源目录相同", directEx.getMessage());

        Path unnormalizedSameDir = sourceDir.resolve(".").resolve("..").resolve(sourceDir.getFileName());
        IllegalArgumentException unnormalizedEx = assertThrows(IllegalArgumentException.class,
                () -> service.copy(plan, unnormalizedSameDir, p -> {
                }));
        assertEquals("目标目录不能与源目录相同", unnormalizedEx.getMessage());
    }

    @Test
    void copyShouldPreserveLastModifiedTimeAndNotOverwriteExistingFile() throws IOException {
        Path sourceDir = Files.createDirectories(tempDir.resolve("src"));
        Path targetDir = Files.createDirectories(tempDir.resolve("dst"));
        Path photo = Files.writeString(sourceDir.resolve("IMG_2022.jpg"), "original-photo-content");
        FileTime expectedTime = FileTime.from(Instant.parse("2022-05-18T10:20:30Z"));
        Files.setLastModifiedTime(photo, expectedTime);

        IosMigrationService service = new IosMigrationService();
        IosMigrationPlan plan = service.scan(sourceDir, null, null, true, true, targetDir, p -> {
        });

        CopyResult firstCopy = service.copy(plan, targetDir, p -> {
        });
        assertTrue(firstCopy.failures().isEmpty());
        assertEquals(1, firstCopy.entries().size());
        Path copiedTarget = firstCopy.entries().get(0).target();
        assertTrue(Files.isRegularFile(copiedTarget));
        assertEquals(expectedTime.toMillis() / 1000, Files.getLastModifiedTime(copiedTarget).toMillis() / 1000);

        // 再次复制同名文件时应追加序号而非覆盖原文件
        CopyResult secondCopy = service.copy(plan, targetDir, p -> {
        });
        assertTrue(secondCopy.failures().isEmpty());
        assertEquals(1, secondCopy.entries().size());
        Path secondTarget = secondCopy.entries().get(0).target();
        assertFalse(copiedTarget.equals(secondTarget));
        assertTrue(Files.isRegularFile(copiedTarget));
        assertTrue(Files.isRegularFile(secondTarget));
    }

    @Test
    void deleteSourcesShouldAbortWhenTargetFileSizeMismatches() throws IOException {
        Path sourceDir = Files.createDirectories(tempDir.resolve("src_del"));
        Path targetDir = Files.createDirectories(tempDir.resolve("dst_del"));
        Path p1 = Files.writeString(sourceDir.resolve("IMG_1.jpg"), "content-111111");
        Path p2 = Files.writeString(sourceDir.resolve("IMG_2.jpg"), "content-222222");

        IosMigrationService service = new IosMigrationService();
        IosMigrationPlan plan = service.scan(sourceDir, null, null, true, true, targetDir, p -> {
        });
        CopyResult copyResult = service.copy(plan, targetDir, p -> {
        });
        assertEquals(2, copyResult.entries().size());

        // 篡改其中一个目标文件大小（截断）
        Files.writeString(copyResult.entries().get(0).target(), "short");

        DeleteResult deleteResult = service.deleteSources(copyResult.entries());
        assertTrue(deleteResult.aborted());
        assertEquals(0, deleteResult.deleted());
        assertEquals(1, deleteResult.missingTargets().size());
        assertTrue(deleteResult.missingTargets().get(0).contains("大小不一致"));
        // 整体终止，两个源文件均不得被删除
        assertTrue(Files.exists(p1));
        assertTrue(Files.exists(p2));
    }

    @Test
    void deleteSourcesShouldDeleteAllWhenTargetsExistAndSizesMatch() throws IOException {
        Path sourceDir = Files.createDirectories(tempDir.resolve("src_ok"));
        Path targetDir = Files.createDirectories(tempDir.resolve("dst_ok"));
        Path p1 = Files.writeString(sourceDir.resolve("IMG_1.jpg"), "ok-content-1");

        IosMigrationService service = new IosMigrationService();
        IosMigrationPlan plan = service.scan(sourceDir, null, null, true, true, targetDir, p -> {
        });
        CopyResult copyResult = service.copy(plan, targetDir, p -> {
        });

        DeleteResult deleteResult = service.deleteSources(copyResult.entries());
        assertFalse(deleteResult.aborted());
        assertEquals(1, deleteResult.deleted());
        assertTrue(deleteResult.failures().isEmpty());
        assertTrue(deleteResult.remainingEntries().isEmpty());
        assertFalse(Files.exists(p1));
        assertTrue(Files.exists(copyResult.entries().get(0).target()));
    }

    @Test
    void validateTargetDirectoryShouldRejectNestedAndMonthSubdirAndAcceptSafeDirectories() throws IOException {
        Path archiveRoot = Files.createDirectories(tempDir.resolve("archive"));
        Path sourceDir = Files.createDirectories(archiveRoot.resolve("photos"));
        Path nestedExisting = Files.createDirectories(sourceDir.resolve("exported"));
        Path nestedNotYetCreated = sourceDir.resolve("future_export").resolve("sub");
        Path monthSourceDir = Files.createDirectories(archiveRoot.resolve("202405"));
        Path regularFileTarget = Files.writeString(tempDir.resolve("not_a_dir.txt"), "x");

        // 相同目录
        assertThrows(IllegalArgumentException.class,
                () -> IosMigrationService.validateTargetDirectory(sourceDir, sourceDir));
        // 目标位于源目录内部（已存在与尚未创建）
        assertThrows(IllegalArgumentException.class,
                () -> IosMigrationService.validateTargetDirectory(sourceDir, nestedExisting));
        assertThrows(IllegalArgumentException.class,
                () -> IosMigrationService.validateTargetDirectory(sourceDir, nestedNotYetCreated));
        // 源目录直接是目标目录的月份子目录
        assertThrows(IllegalArgumentException.class,
                () -> IosMigrationService.validateTargetDirectory(monthSourceDir, archiveRoot));
        // 目标路径是普通文件而非目录
        assertThrows(IllegalArgumentException.class,
                () -> IosMigrationService.validateTargetDirectory(sourceDir, regularFileTarget));

        // 合法场景：兄弟目录 或 非月份子目录的父目录
        assertDoesNotThrow(() -> IosMigrationService.validateTargetDirectory(sourceDir, tempDir.resolve("other_dst")));
        assertDoesNotThrow(() -> IosMigrationService.validateTargetDirectory(sourceDir, archiveRoot));
    }

    @Test
    void copyShouldSkipPerFileSameParentDirEvenWhenPlanSourceDirIsNull() throws IOException {
        Path archiveRoot = Files.createDirectories(tempDir.resolve("archive_null_src"));
        Path monthDir = Files.createDirectories(archiveRoot.resolve("202405"));
        Path photo = Files.writeString(monthDir.resolve("IMG_1.jpg"), "photo-data");
        IosMigrationFile file = new IosMigrationFile(photo, Files.size(photo), "202405", FileType.IMAGE);
        IosMigrationPlan planWithoutSourceDir = new IosMigrationPlan(
                List.of(file), List.of(new MonthlyStat("202405", 1, file.size())), file.size(), 0, 0);

        IosMigrationService service = new IosMigrationService();
        CopyResult result = service.copy(planWithoutSourceDir, archiveRoot, p -> {
        });

        assertTrue(result.entries().isEmpty());
        assertEquals(1, result.failures().size());
        assertTrue(result.failures().get(0).contains("目标目录与源文件所在目录相同"));
    }

    @Test
    void deleteSourcesShouldRejectNullAndAbortEntireBatchWhenAnyEntryPointsToSamePhysicalFile() throws IOException {
        IosMigrationService service = new IosMigrationService();
        assertThrows(NullPointerException.class, () -> service.deleteSources(null));

        Path srcDir = Files.createDirectories(tempDir.resolve("same_src"));
        Path dstDir = Files.createDirectories(tempDir.resolve("same_dst"));
        Path validSrc = Files.writeString(srcDir.resolve("IMG_VALID.jpg"), "valid-123");
        Path validDst = Files.writeString(dstDir.resolve("IMG_VALID.jpg"), "valid-123");
        Path selfFile = Files.writeString(srcDir.resolve("IMG_SELF.jpg"), "self-456");

        List<MigrationEntry> entries = List.of(
                new MigrationEntry(validSrc, validDst, Files.size(validSrc)),
                new MigrationEntry(selfFile, selfFile, Files.size(selfFile))
        );

        DeleteResult result = service.deleteSources(entries);
        assertTrue(result.aborted());
        assertEquals(0, result.deleted());
        assertTrue(result.missingTargets().stream().anyMatch(msg -> msg.contains("同一物理文件")));
        // 整批中止：连同批次里合法的 validSrc 也绝不能被删除
        assertTrue(Files.exists(validSrc));
        assertTrue(Files.exists(selfFile));
    }

    @Test
    void copyShouldTolerateTwoSecondMtimeDiffAndIgnoreSetLastModifiedTimeFailure() throws IOException {
        Path sourceDir = Files.createDirectories(tempDir.resolve("mtime_src"));
        Path targetDir1 = Files.createDirectories(tempDir.resolve("mtime_dst1"));
        Path targetDir2 = Files.createDirectories(tempDir.resolve("mtime_dst2"));
        Path photo = Files.writeString(sourceDir.resolve("IMG_MTIME.jpg"), "mtime-content");
        FileTime sourceTime = FileTime.from(Instant.parse("2023-08-10T12:00:00Z"));
        Files.setLastModifiedTime(photo, sourceTime);

        // 1) 目标 mtime 偏差 1500ms (<= 2000ms)：不重试写入 mtime 且复制成功
        AtomicInteger writeCalls1 = new AtomicInteger(0);
        IosMigrationService tolerantService = new IosMigrationService() {
            @Override
            protected FileTime readLastModifiedTime(Path path) throws IOException {
                if (path.startsWith(targetDir1)) {
                    return FileTime.fromMillis(sourceTime.toMillis() + 1500L);
                }
                return super.readLastModifiedTime(path);
            }

            @Override
            protected void writeLastModifiedTime(Path path, FileTime time) throws IOException {
                writeCalls1.incrementAndGet();
                super.writeLastModifiedTime(path, time);
            }
        };
        IosMigrationPlan plan = tolerantService.scan(sourceDir, null, null, true, true, null, p -> {
        });
        CopyResult res1 = tolerantService.copy(plan, targetDir1, p -> {
        });
        assertTrue(res1.failures().isEmpty());
        assertEquals(1, res1.entries().size());
        assertEquals(0, writeCalls1.get());

        // 2) 目标 mtime 偏差 5000ms (> 2000ms) 且 setLastModifiedTime 抛 IOException：仅记录告警，不让已完成复制失败
        AtomicInteger writeCalls2 = new AtomicInteger(0);
        IosMigrationService readOnlyAttrService = new IosMigrationService() {
            @Override
            protected FileTime readLastModifiedTime(Path path) throws IOException {
                if (path.startsWith(targetDir2)) {
                    return FileTime.fromMillis(sourceTime.toMillis() + 5000L);
                }
                return super.readLastModifiedTime(path);
            }

            @Override
            protected void writeLastModifiedTime(Path path, FileTime time) throws IOException {
                writeCalls2.incrementAndGet();
                throw new IOException("Read-only target attribute");
            }
        };
        CopyResult res2 = readOnlyAttrService.copy(plan, targetDir2, p -> {
        });
        assertTrue(res2.failures().isEmpty());
        assertEquals(1, res2.entries().size());
        assertEquals(1, writeCalls2.get());
        assertTrue(Files.isRegularFile(res2.entries().get(0).target()));
    }

    @Test
    void copyShouldCleanupNewlyCreatedPartialTargetOnIoExceptionButNeverDeletePreExistingFile() throws IOException {
        Path sourceDir = Files.createDirectories(tempDir.resolve("partial_src"));
        Path targetDir = Files.createDirectories(tempDir.resolve("partial_dst"));
        Path photo = Files.writeString(sourceDir.resolve("IMG_FAIL.jpg"), "full-photo-data");
        FileTime sourceTime = FileTime.from(Instant.parse("2023-09-01T08:00:00Z"));
        Files.setLastModifiedTime(photo, sourceTime);

        // 1) 复制中途写入半截文件后抛 IOException：必须清理新建的残留文件
        AtomicReference<Path> partialTargetRef = new AtomicReference<>();
        IosMigrationService failingCopyService = new IosMigrationService() {
            @Override
            protected void copyFile(Path source, Path target) throws IOException {
                partialTargetRef.set(target);
                Files.writeString(target, "half");
                throw new IOException("simulated disk full");
            }
        };
        IosMigrationPlan plan = failingCopyService.scan(sourceDir, null, null, true, true, null, p -> {
        });
        CopyResult failRes = failingCopyService.copy(plan, targetDir, p -> {
        });
        assertTrue(failRes.entries().isEmpty());
        assertEquals(1, failRes.failures().size());
        assertFalse(Files.exists(partialTargetRef.get()));

        // 2) 竞态导致目标文件已由外部提前创建并抛出 FileAlreadyExistsException：绝不可删除已存在文件
        AtomicReference<Path> racedTargetRef = new AtomicReference<>();
        IosMigrationService raceService = new IosMigrationService() {
            @Override
            protected void copyFile(Path source, Path target) throws IOException {
                racedTargetRef.set(target);
                Files.writeString(target, "pre-existing-valuable-data");
                throw new FileAlreadyExistsException(target.toString());
            }
        };
        CopyResult raceRes = raceService.copy(plan, targetDir, p -> {
        });
        assertTrue(raceRes.entries().isEmpty());
        assertEquals(1, raceRes.failures().size());
        assertTrue(Files.exists(racedTargetRef.get()));
        assertEquals("pre-existing-valuable-data", Files.readString(racedTargetRef.get()));
    }

    @Test
    void scanShouldEmitProgressOnEmptyDirAndSortDeterministicallyAcrossSubdirectories() throws IOException {
        Path emptyDir = Files.createDirectories(tempDir.resolve("empty_src"));
        List<Double> progressEvents = new ArrayList<>();
        IosMigrationService service = new IosMigrationService();
        IosMigrationPlan emptyPlan = service.scan(emptyDir, null, null, true, true, null, progressEvents::add);
        assertEquals(0, emptyPlan.fileCount());
        assertEquals(List.of(1.0), progressEvents);

        // 同名文件分布在不同子目录时，按完整规范化路径稳定排序
        Path multiDir = Files.createDirectories(tempDir.resolve("multi_src"));
        Path dirB = Files.createDirectories(multiDir.resolve("dir_b"));
        Path dirA = Files.createDirectories(multiDir.resolve("dir_a"));
        Path fileB = Files.writeString(dirB.resolve("IMG_001.jpg"), "b");
        Path fileA = Files.writeString(dirA.resolve("IMG_001.jpg"), "a");

        IosMigrationPlan sortedPlan = service.scan(multiDir, null, null, true, true, null, p -> {
        });
        assertEquals(2, sortedPlan.fileCount());
        assertEquals(fileA, sortedPlan.files().get(0).source());
        assertEquals(fileB, sortedPlan.files().get(1).source());
    }

    @Test
    void panelDateAndPathParsersShouldUseStrictDateAndGuardInvalidPath() {
        assertNull(IosMigrationPanel.parseDate("", "开始时间"));
        assertNull(IosMigrationPanel.parseDate("   ", "开始时间"));
        assertEquals(LocalDate.of(2024, 2, 29), IosMigrationPanel.parseDate("20240229", "开始时间"));
        // 严格日期校验：非法日期 20240230 与平年 20230229 必须被拒绝
        assertThrows(IllegalArgumentException.class, () -> IosMigrationPanel.parseDate("20240230", "开始时间"));
        assertThrows(IllegalArgumentException.class, () -> IosMigrationPanel.parseDate("20230229", "截止时间"));

        // 非法路径字符（含 NUL 字节）应转换为清晰的 IllegalArgumentException 而非未捕获 InvalidPathException
        assertThrows(IllegalArgumentException.class, () -> IosMigrationPanel.parsePath("invalid\0path", "源文件夹"));
    }
}
