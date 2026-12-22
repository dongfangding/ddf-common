package com.ddf.boot.common.script.file.dedup;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * iOS 照片 / 视频迁移服务。
 *
 * <p>流程固定为：扫描（按时间范围 + 类型过滤） → 预览（文件数 / 总大小 / 每月分布） → 复制迁移（按月份目录）
 * → 校验目标存在后删除源文件。迁移一律为复制操作，源文件只有在用户显式点击删除按钮后才会被删除。</p>
 *
 * <p>时间口径统一取文件最后修改时间（{@link Files#getLastModifiedTime}），筛选区间与月份目录使用同一个时间戳。</p>
 */
public class IosMigrationService {

    private static final Logger LOG = Logger.getLogger(IosMigrationService.class.getName());
    private static final long MTIME_TOLERANCE_MILLIS = 2000L;
    private static final Pattern MONTH_DIR_PATTERN = Pattern.compile("\\d{6}");

    public enum FileType {
        IMAGE("图片"), VIDEO("视频");

        private final String label;

        FileType(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public static final Set<String> IMAGE_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif", "tif", "tiff", "livp");
    public static final Set<String> VIDEO_EXTENSIONS = Set.of(
            "mov", "mp4", "m4v", "avi", "3gp", "mpg", "mpeg", "wmv", "flv", "mkv", "webm");

    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyyMM");

    /** 预览阶段的一条待迁移文件记录，此时尚未确定目标路径。 */
    public record IosMigrationFile(Path source, long size, String month, FileType type) {
    }

    /** 按月汇总统计。 */
    public record MonthlyStat(String month, int fileCount, long totalSize) {
    }

    /** 扫描预览结果。 */
    public record IosMigrationPlan(Path sourceDir, List<IosMigrationFile> files, List<MonthlyStat> monthlyStats,
                                   long totalSize, int typeSkipped, int rangeSkipped) {
        public IosMigrationPlan(List<IosMigrationFile> files, List<MonthlyStat> monthlyStats, long totalSize,
                                int typeSkipped, int rangeSkipped) {
            this(null, files, monthlyStats, totalSize, typeSkipped, rangeSkipped);
        }

        public int fileCount() {
            return files.size();
        }

        public int imageCount() {
            return (int) files.stream().filter(f -> f.type() == FileType.IMAGE).count();
        }

        public int videoCount() {
            return (int) files.stream().filter(f -> f.type() == FileType.VIDEO).count();
        }
    }

    /** 迁移成功后的一条源 → 目标映射，删除源文件时按它逐个校验。 */
    public record MigrationEntry(Path source, Path target, long size) {
    }

    /** 迁移结果。 */
    public record CopyResult(List<MigrationEntry> entries, List<String> failures) {
        public long copiedSize() {
            return entries.stream().mapToLong(MigrationEntry::size).sum();
        }
    }

    /** 删除源文件结果。 */
    public record DeleteResult(boolean aborted, List<String> missingTargets, int deleted, List<String> failures,
                               List<MigrationEntry> remainingEntries) {
        public DeleteResult(boolean aborted, List<String> missingTargets, int deleted, List<String> failures) {
            this(aborted, missingTargets, deleted, failures, List.of());
        }
    }

    /**
     * 校验目标目录与源目录之间的关系是否安全，防止自覆盖、嵌套自复制及月份目录反向重叠。
     *
     * @param sourceDir  源目录，可为 null（仅校验目标路径自身）
     * @param targetRoot 目标根目录
     */
    public static void validateTargetDirectory(Path sourceDir, Path targetRoot) {
        Objects.requireNonNull(targetRoot, "targetRoot 不能为空");
        if (Files.exists(targetRoot) && !Files.isDirectory(targetRoot)) {
            throw new IllegalArgumentException("目标路径不是有效目录: " + targetRoot);
        }
        if (sourceDir == null) {
            return;
        }
        Path canonicalSource = resolveCanonicalPath(sourceDir);
        Path canonicalTarget = resolveCanonicalPath(targetRoot);
        if (canonicalSource.equals(canonicalTarget)
                || (Files.exists(sourceDir) && Files.exists(targetRoot) && isSameFileSafe(sourceDir, targetRoot))) {
            throw new IllegalArgumentException("目标目录不能与源目录相同");
        }
        if (canonicalTarget.startsWith(canonicalSource)) {
            throw new IllegalArgumentException("目标目录不能位于源目录内部");
        }
        Path sourceParent = canonicalSource.getParent();
        Path sourceName = canonicalSource.getFileName();
        if (sourceParent != null && sourceName != null
                && canonicalTarget.equals(sourceParent)
                && MONTH_DIR_PATTERN.matcher(sourceName.toString()).matches()) {
            throw new IllegalArgumentException("源目录不能直接是目标目录的月份子目录");
        }
    }

    /**
     * 扫描源目录，按类型与时间范围过滤，并按月汇总。
     *
     * @param sourceDir      源目录
     * @param startTime      开始时间（含），null 表示不限
     * @param endTime        截止时间（含），null 表示不限
     * @param includeImages  是否包含图片
     * @param includeVideos  是否包含视频
     * @param excludeRoot    需要排除的目录（目标目录位于源目录内部时避免自扫描），可为 null
     * @param onProgress     进度回调，取值 0.0 ~ 1.0
     */
    public IosMigrationPlan scan(Path sourceDir, LocalDateTime startTime, LocalDateTime endTime,
                                 boolean includeImages, boolean includeVideos, Path excludeRoot,
                                 Consumer<Double> onProgress) throws IOException {
        Path normalizedSource = sourceDir.toAbsolutePath().normalize();
        Path excluded = excludeRoot == null ? null : excludeRoot.toAbsolutePath().normalize();
        Path effectiveExcluded = (excluded != null && excluded.startsWith(normalizedSource)
                && !excluded.equals(normalizedSource)) ? excluded : null;

        List<Path> allFiles = new ArrayList<>();
        Files.walkFileTree(sourceDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (effectiveExcluded != null && dir.toAbsolutePath().normalize().startsWith(effectiveExcluded)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile()) {
                    Path normalized = file.toAbsolutePath().normalize();
                    if (effectiveExcluded == null || !normalized.startsWith(effectiveExcluded)) {
                        allFiles.add(file);
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
                if (file.equals(sourceDir)) {
                    throw exc;
                }
                LOG.log(Level.WARNING, "跳过不可访问的路径: " + file, exc);
                return FileVisitResult.CONTINUE;
            }
        });
        allFiles.sort(Comparator.comparing(p -> p.toAbsolutePath().normalize().toString()));

        List<IosMigrationFile> matched = new ArrayList<>();
        int typeSkipped = 0;
        int rangeSkipped = 0;
        int processed = 0;
        int total = allFiles.size();
        if (total == 0) {
            if (onProgress != null) {
                onProgress.accept(1.0);
            }
        } else {
            for (Path file : allFiles) {
                FileType type = resolveType(file.getFileName().toString());
                boolean typeSelected = type != null
                        && (type == FileType.IMAGE ? includeImages : includeVideos);
                if (!typeSelected) {
                    typeSkipped++;
                } else {
                    LocalDateTime modified = LocalDateTime.ofInstant(Files.getLastModifiedTime(file).toInstant(),
                            ZoneId.systemDefault());
                    boolean inRange = (startTime == null || !modified.isBefore(startTime))
                            && (endTime == null || !modified.isAfter(endTime));
                    if (inRange) {
                        matched.add(new IosMigrationFile(file, Files.size(file), MONTH_FMT.format(modified), type));
                    } else {
                        rangeSkipped++;
                    }
                }
                processed++;
                if (onProgress != null) {
                    onProgress.accept((double) processed / total);
                }
            }
        }

        TreeMap<String, MonthlyStat> byMonth = new TreeMap<>();
        for (IosMigrationFile file : matched) {
            MonthlyStat old = byMonth.get(file.month());
            byMonth.put(file.month(), old == null
                    ? new MonthlyStat(file.month(), 1, file.size())
                    : new MonthlyStat(file.month(), old.fileCount() + 1, old.totalSize() + file.size()));
        }

        long totalSize = matched.stream().mapToLong(IosMigrationFile::size).sum();
        return new IosMigrationPlan(normalizedSource, matched, List.copyOf(byMonth.values()), totalSize,
                typeSkipped, rangeSkipped);
    }

    /**
     * 将预览出的文件复制到目标目录，按月份分子目录。目标已存在同名文件时追加序号，不覆盖。
     *
     * @param plan      预览结果
     * @param targetRoot 目标根目录
     * @param onProgress 进度回调，取值 0.0 ~ 1.0
     */
    public CopyResult copy(IosMigrationPlan plan, Path targetRoot, Consumer<Double> onProgress) {
        Objects.requireNonNull(plan, "plan 不能为空");
        Objects.requireNonNull(targetRoot, "targetRoot 不能为空");
        validateTargetDirectory(plan.sourceDir(), targetRoot);

        List<MigrationEntry> entries = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        int total = plan.files().size();
        int processed = 0;
        if (total == 0) {
            if (onProgress != null) {
                onProgress.accept(1.0);
            }
            return new CopyResult(entries, failures);
        }
        for (IosMigrationFile file : plan.files()) {
            Path target = null;
            boolean targetPreExisted = false;
            try {
                Path targetDir = targetRoot.resolve(file.month());
                Path canonicalFileParent = resolveCanonicalPath(file.source()).getParent();
                Path canonicalTargetDir = resolveCanonicalPath(targetDir);
                if (canonicalFileParent != null && canonicalTargetDir.equals(canonicalFileParent)) {
                    failures.add(file.source() + " 目标目录与源文件所在目录相同，已跳过");
                } else {
                    Files.createDirectories(targetDir);
                    target = resolveUniqueFile(targetDir, file.source().getFileName().toString());
                    targetPreExisted = Files.exists(target);
                    if (targetPreExisted && isSameFileSafe(file.source(), target)) {
                        failures.add(file.source() + " 目标文件与源文件相同，已跳过");
                    } else {
                        FileTime sourceLastModified = readLastModifiedTime(file.source());
                        copyFile(file.source(), target);
                        preserveLastModifiedTime(target, sourceLastModified);
                        long copiedSize = Files.size(target);
                        if (copiedSize != file.size()) {
                            failures.add(file.source() + " 复制后大小不一致(源=" + file.size() + " 目标=" + copiedSize + ")");
                            if (!targetPreExisted) {
                                deleteQuietly(target);
                            }
                        } else {
                            entries.add(new MigrationEntry(file.source(), target, file.size()));
                        }
                    }
                }
            } catch (IOException e) {
                if (target != null && !targetPreExisted && !(e instanceof FileAlreadyExistsException)) {
                    deleteQuietly(target);
                }
                failures.add(file.source() + " 复制失败: " + e.getMessage());
            }
            processed++;
            if (onProgress != null) {
                onProgress.accept((double) processed / total);
            }
        }
        return new CopyResult(entries, failures);
    }

    /**
     * 删除源文件。删除前先逐个校验对应目标文件是否存在、与源文件非同一物理文件且大小一致，任意一个不通过则整体终止，不删除任何文件。
     *
     * @param entries 迁移成功的源 → 目标映射
     */
    public DeleteResult deleteSources(List<MigrationEntry> entries) {
        Objects.requireNonNull(entries, "entries 不能为空");
        List<String> missing = new ArrayList<>();
        for (MigrationEntry entry : entries) {
            if (entry == null || entry.source() == null || entry.target() == null) {
                missing.add("存在空的迁移记录，已中止删除");
                continue;
            }
            if (!Files.isRegularFile(entry.target())) {
                missing.add(entry.source() + " → 目标文件不存在: " + entry.target());
                continue;
            }
            try {
                if (Files.exists(entry.source()) && Files.isSameFile(entry.source(), entry.target())) {
                    missing.add(entry.source() + " → 源文件与目标文件指向同一物理文件: " + entry.target());
                    continue;
                }
                long targetSize = Files.size(entry.target());
                if (targetSize != entry.size()) {
                    missing.add(entry.source() + " → 目标文件大小不一致(预期=" + entry.size()
                            + " 实际=" + targetSize + "): " + entry.target());
                }
            } catch (IOException e) {
                missing.add(entry.source() + " → 无法读取目标文件大小(" + e.getMessage() + "): " + entry.target());
            }
        }
        if (!missing.isEmpty()) {
            return new DeleteResult(true, missing, 0, List.of(), List.copyOf(entries));
        }

        int deleted = 0;
        List<String> failures = new ArrayList<>();
        List<MigrationEntry> remaining = new ArrayList<>();
        for (MigrationEntry entry : entries) {
            try {
                if (Files.deleteIfExists(entry.source())) {
                    deleted++;
                }
            } catch (IOException e) {
                failures.add(entry.source() + " 删除失败: " + e.getMessage());
                remaining.add(entry);
            }
        }
        return new DeleteResult(false, List.of(), deleted, failures, List.copyOf(remaining));
    }

    /** 按扩展名识别文件类型，不是图片也不是视频时返回 null。 */
    public static FileType resolveType(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) {
            return null;
        }
        String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (IMAGE_EXTENSIONS.contains(ext)) {
            return FileType.IMAGE;
        }
        if (VIDEO_EXTENSIONS.contains(ext)) {
            return FileType.VIDEO;
        }
        return null;
    }

    /**
     * 执行单文件拷贝并尝试保留原始文件属性（不覆盖已有目标文件；子类或测试可覆写以模拟 IO 行为）。
     *
     * @param source 源文件路径
     * @param target 目标文件路径
     * @throws IOException 拷贝失败时抛出
     */
    protected void copyFile(Path source, Path target) throws IOException {
        Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
    }

    /**
     * 读取指定路径的最后修改时间（子类或测试可覆写）。
     *
     * @param path 目标路径
     * @return 文件最后修改时间
     * @throws IOException 读取失败时抛出
     */
    protected FileTime readLastModifiedTime(Path path) throws IOException {
        return Files.getLastModifiedTime(path);
    }

    /**
     * 回写指定路径的最后修改时间（子类或测试可覆写）。
     *
     * @param path 目标路径
     * @param time 待写入的最后修改时间
     * @throws IOException 写入失败时抛出
     */
    protected void writeLastModifiedTime(Path path, FileTime time) throws IOException {
        Files.setLastModifiedTime(path, time);
    }

    private void preserveLastModifiedTime(Path target, FileTime sourceLastModified) {
        try {
            FileTime targetLastModified = readLastModifiedTime(target);
            long diffMillis = Math.abs(sourceLastModified.toMillis() - targetLastModified.toMillis());
            if (diffMillis > MTIME_TOLERANCE_MILLIS) {
                writeLastModifiedTime(target, sourceLastModified);
            }
        } catch (IOException e) {
            LOG.log(Level.WARNING, "保留目标文件修改时间失败，已忽略: " + target, e);
        }
    }

    private static void deleteQuietly(Path target) {
        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "清理残留目标文件失败: " + target, e);
        }
    }

    private static boolean isSameFileSafe(Path first, Path second) {
        try {
            return Files.isSameFile(first, second);
        } catch (IOException ignored) {
            return false;
        }
    }

    private static Path resolveCanonicalPath(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        if (Files.exists(normalized)) {
            try {
                return normalized.toRealPath();
            } catch (IOException ignored) {
                return normalized;
            }
        }
        Path current = normalized;
        List<Path> missingParts = new ArrayList<>();
        while (current != null && !Files.exists(current)) {
            if (current.getFileName() != null) {
                missingParts.add(current.getFileName());
            }
            current = current.getParent();
        }
        if (current == null) {
            return normalized;
        }
        try {
            Path resolved = current.toRealPath();
            for (int i = missingParts.size() - 1; i >= 0; i--) {
                resolved = resolved.resolve(missingParts.get(i));
            }
            return resolved.normalize();
        } catch (IOException ignored) {
            return normalized;
        }
    }

    private Path resolveUniqueFile(Path dir, String fileName) {
        Path candidate = dir.resolve(fileName);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        int lastDot = fileName.lastIndexOf('.');
        String base = lastDot > 0 ? fileName.substring(0, lastDot) : fileName;
        String ext = lastDot > 0 ? fileName.substring(lastDot) : "";
        for (int i = 1; ; i++) {
            candidate = dir.resolve(base + "_" + i + ext);
            if (!Files.exists(candidate)) {
                return candidate;
            }
        }
    }
}
