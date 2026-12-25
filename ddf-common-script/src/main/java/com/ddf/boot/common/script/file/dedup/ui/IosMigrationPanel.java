package com.ddf.boot.common.script.file.dedup.ui;

import com.ddf.boot.common.script.file.dedup.IosMigrationService;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.CopyResult;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.DeleteResult;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.IosMigrationPlan;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.MigrationEntry;
import com.ddf.boot.common.script.file.dedup.IosMigrationService.MonthlyStat;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.DirectoryChooser;
import javafx.stage.Window;

/**
 * iOS 照片 / 视频迁移面板。
 * <p>必须先【预览】看到文件数、总大小与每月分布，按钮才变为【迁移】；迁移完成后再由用户显式点击【删除源文件】，
 * 删除前会逐个校验目标文件是否存在，任一缺失则整体终止。</p>
 */
public class IosMigrationPanel extends VBox {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(
            ResolverStyle.STRICT);
    private static final long PROGRESS_THROTTLE_NANOS = 50_000_000L;

    private final TextField sourceDirField = new TextField();
    private final TextField targetDirField = new TextField();
    private final Button sourceBrowseButton;
    private final Button targetBrowseButton;
    private final TextField startTimeField = new TextField();
    private final TextField endTimeField = new TextField();
    private final CheckBox imageCheckBox = new CheckBox("图片");
    private final CheckBox videoCheckBox = new CheckBox("视频");
    private final Button actionButton = new Button("预览");
    private final CheckBox deleteSourceCheckBox = new CheckBox("迁移后删除源文件");
    private final Button deleteButton = new Button("删除源文件");
    private final ProgressBar progressBar = new ProgressBar(0);
    private final Label statusLabel = new Label("就绪");
    private final Label summaryLabel = new Label();
    private final TableView<MonthlyStat> monthlyTable = new TableView<>();
    private final ObservableList<MonthlyStat> monthlyStats = FXCollections.observableArrayList();

    private final IosMigrationService service = new IosMigrationService();

    private IosMigrationPlan currentPlan;
    private List<MigrationEntry> migratedEntries = List.of();
    /**
     * 每次筛选条件变化自增，用于丢弃扫描期间条件被改动作废的预览结果。
     */
    private int planGeneration;
    /**
     * 任一后台任务（预览 / 迁移 / 删除）运行期间为 true，统一互斥并禁用控件。
     */
    private boolean busy;

    public IosMigrationPanel() {
        setPadding(new Insets(12));
        setSpacing(8);

        Label title = new Label("iOS 迁移专用");
        title.setFont(Font.font(null, FontWeight.BOLD, 16));

        Label desc = new Label("按文件最后修改时间筛选 iOS 照片 / 视频，并按月份目录复制到目标目录。\n"
                + "  • 选择源文件夹后，可再设置开始时间 / 截止时间（格式 20240101，留空表示不限）\n"
                + "  • 勾选需要迁移的类型：图片（jpg/heic/png…）、视频（mov/mp4/m4v…）\n"
                + "  • 必须先点【预览】查看文件数、总大小和每月分布，预览完成后按钮才变为【迁移】\n"
                + "  • 迁移为复制操作；勾选“迁移后删除源文件”后，迁移完成会出现【删除源文件】按钮\n"
                + "  • 删除前逐个校验目标文件是否存在，任一缺失则整体终止，不删除任何文件");
        desc.setWrapText(true);
        desc.setFont(Font.font(null, 12));
        // 表格会抢占剩余高度，这里让说明文字保持自然高度不被压成一行
        desc.setMinHeight(Region.USE_PREF_SIZE);

        imageCheckBox.setSelected(true);
        videoCheckBox.setSelected(true);
        startTimeField.setPromptText("yyyyMMdd");
        endTimeField.setPromptText("yyyyMMdd");

        sourceBrowseButton = createBrowseButton(sourceDirField);
        targetBrowseButton = createBrowseButton(targetDirField);
        HBox srcRow = new HBox(8, new Label("源文件夹:"), sourceDirField, sourceBrowseButton);
        HBox tgtRow = new HBox(8, new Label("目标文件夹:"), targetDirField, targetBrowseButton);
        HBox timeRow = new HBox(8, new Label("时间范围:"), new Label("开始"), startTimeField, new Label("截止"),
                endTimeField);
        HBox typeRow = new HBox(8, new Label("迁移类型:"), imageCheckBox, videoCheckBox);
        HBox actionRow = new HBox(8, actionButton, deleteSourceCheckBox, deleteButton, progressBar, statusLabel);
        HBox.setHgrow(progressBar, Priority.ALWAYS);
        progressBar.setMaxWidth(Double.MAX_VALUE);

        actionButton.setOnAction(e -> {
            if (currentPlan == null) {
                startPreview();
            } else {
                startMigrate();
            }
        });
        deleteSourceCheckBox.setDisable(true);
        deleteSourceCheckBox.setOnAction(e -> refreshDeleteButton());
        deleteButton.setVisible(false);
        deleteButton.setManaged(false);
        deleteButton.setOnAction(e -> startDelete());

        summaryLabel.setFont(Font.font(null, FontWeight.BOLD, 13));
        summaryLabel.setWrapText(true);

        monthlyTable.setItems(monthlyStats);
        monthlyTable.setPlaceholder(new Label("尚未预览"));
        TableColumn<MonthlyStat, String> monthCol = new TableColumn<>("月份");
        monthCol.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().month()));
        TableColumn<MonthlyStat, String> countCol = new TableColumn<>("文件数");
        countCol.setCellValueFactory(d -> new ReadOnlyStringWrapper(String.valueOf(d.getValue().fileCount())));
        TableColumn<MonthlyStat, String> sizeCol = new TableColumn<>("大小");
        sizeCol.setCellValueFactory(d -> new ReadOnlyStringWrapper(formatSize(d.getValue().totalSize())));
        monthlyTable.getColumns().addAll(monthCol, countCol, sizeCol);
        monthlyTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        VBox.setVgrow(monthlyTable, Priority.ALWAYS);

        getChildren().addAll(title, desc, srcRow, tgtRow, timeRow, typeRow, actionRow, summaryLabel, monthlyTable);

        sourceDirField.textProperty().addListener((obs, old, val) -> resetToPreview());
        targetDirField.textProperty().addListener((obs, old, val) -> resetToPreview());
        startTimeField.textProperty().addListener((obs, old, val) -> resetToPreview());
        endTimeField.textProperty().addListener((obs, old, val) -> resetToPreview());
        imageCheckBox.selectedProperty().addListener((obs, old, val) -> resetToPreview());
        videoCheckBox.selectedProperty().addListener((obs, old, val) -> resetToPreview());
    }

    /**
     * 筛选条件变化后预览结果即失效，按钮退回【预览】，必须重新预览后才能迁移。
     */
    private void resetToPreview() {
        planGeneration++;
        if (currentPlan == null && migratedEntries.isEmpty()) {
            return;
        }
        currentPlan = null;
        migratedEntries = List.of();
        actionButton.setText("预览");
        summaryLabel.setText("");
        monthlyStats.clear();
        deleteButton.setVisible(false);
        deleteButton.setManaged(false);
        deleteSourceCheckBox.setSelected(false);
        deleteSourceCheckBox.setDisable(true);
        refreshDeleteButton();
        progressBar.setProgress(0);
        statusLabel.setText("筛选条件已变更，请重新预览");
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        setFilterControlsDisabled(busy);
        actionButton.setDisable(busy);
        if (busy) {
            deleteSourceCheckBox.setDisable(true);
            deleteButton.setDisable(true);
        } else {
            boolean canEnableDeleteCheck = currentPlan != null || !migratedEntries.isEmpty();
            deleteSourceCheckBox.setDisable(!canEnableDeleteCheck);
            refreshDeleteButton();
        }
    }

    private void setFilterControlsDisabled(boolean disabled) {
        sourceDirField.setDisable(disabled);
        targetDirField.setDisable(disabled);
        sourceBrowseButton.setDisable(disabled);
        targetBrowseButton.setDisable(disabled);
        startTimeField.setDisable(disabled);
        endTimeField.setDisable(disabled);
        imageCheckBox.setDisable(disabled);
        videoCheckBox.setDisable(disabled);
    }

    private Button createBrowseButton(TextField target) {
        Button btn = new Button("浏览...");
        btn.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("选择目录");
            Window owner = getScene() != null ? getScene().getWindow() : null;
            File dir = chooser.showDialog(owner);
            if (dir != null) {
                target.setText(dir.getAbsolutePath());
            }
        });
        return btn;
    }

    private void showAlert(String title, String msg) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        Window owner = getScene() != null ? getScene().getWindow() : null;
        if (owner != null) {
            alert.initOwner(owner);
        }
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(msg);
        alert.showAndWait();
    }

    /**
     * 解析 {@code yyyyMMdd} 格式的筛选日期字符串；空白返回 {@code null}，格式非法时抛出含字段标签的 {@link IllegalArgumentException}。
     *
     * @param text 待解析日期文本
     * @param label 界面字段名称（用于错误提示）
     * @return 解析后的 {@link LocalDate}，输入空白时返回 {@code null}
     */
    public static LocalDate parseDate(String text, String label) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(value, DATE_FMT);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(label + "格式错误: " + value + "（示例 20240101）");
        }
    }

    /**
     * 解析用户输入的文件系统路径；非法路径语法时抛出含字段标签的 {@link IllegalArgumentException}。
     *
     * @param text 待解析路径文本
     * @param label 界面字段名称（用于错误提示）
     * @return 解析后的 {@link Path}
     */
    public static Path parsePath(String text, String label) {
        try {
            return Path.of(text);
        } catch (InvalidPathException e) {
            throw new IllegalArgumentException(label + "路径格式非法: " + text, e);
        }
    }

    private static void startDaemonThread(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }

    private void startPreview() {
        if (busy) {
            return;
        }
        String srcText = sourceDirField.getText().trim();
        if (srcText.isEmpty()) {
            showAlert("错误", "请先选择源文件夹");
            return;
        }
        Path sourceDir;
        try {
            sourceDir = parsePath(srcText, "源文件夹");
        } catch (IllegalArgumentException e) {
            showAlert("错误", e.getMessage());
            return;
        }
        if (!Files.isDirectory(sourceDir)) {
            showAlert("错误", "源路径不是有效目录: " + srcText);
            return;
        }
        if (!imageCheckBox.isSelected() && !videoCheckBox.isSelected()) {
            showAlert("错误", "请至少勾选一种迁移类型");
            return;
        }

        LocalDate startDate;
        LocalDate endDate;
        try {
            startDate = parseDate(startTimeField.getText(), "开始时间");
            endDate = parseDate(endTimeField.getText(), "截止时间");
        } catch (IllegalArgumentException e) {
            showAlert("错误", e.getMessage());
            return;
        }
        // 截止日期含当天最后一刻，避免漏掉截止当天的文件
        final LocalDateTime startTime = startDate == null ? null : startDate.atStartOfDay();
        final LocalDateTime endTime = endDate == null ? null : endDate.atTime(LocalTime.MAX);
        if (startTime != null && endTime != null && startTime.isAfter(endTime)) {
            showAlert("错误", "开始时间不能晚于截止时间");
            return;
        }

        String tgtText = targetDirField.getText().trim();
        final Path excludeRoot;
        try {
            excludeRoot = tgtText.isEmpty() ? null : parsePath(tgtText, "目标文件夹");
        } catch (IllegalArgumentException e) {
            showAlert("错误", e.getMessage());
            return;
        }
        final boolean useImages = imageCheckBox.isSelected();
        final boolean useVideos = videoCheckBox.isSelected();
        final int generation = ++planGeneration;

        setBusy(true);
        progressBar.setProgress(0);
        statusLabel.setText("预览中...");
        monthlyStats.clear();
        summaryLabel.setText("");

        Consumer<Double> throttledProgress = throttleProgress(p -> Platform.runLater(() -> {
            if (generation != planGeneration) {
                return;
            }
            progressBar.setProgress(p);
            statusLabel.setText(String.format("预览中... %.0f%%", p * 100));
        }));

        startDaemonThread("ios-migration-preview", () -> {
            try {
                IosMigrationPlan plan = service.scan(sourceDir, startTime, endTime, useImages, useVideos, excludeRoot,
                        throttledProgress);
                Platform.runLater(() -> {
                    if (generation != planGeneration) {
                        // 扫描期间筛选条件被改动，本次结果作废
                        setBusy(false);
                        progressBar.setProgress(0);
                        statusLabel.setText("筛选条件已变更，请重新预览");
                        return;
                    }
                    migratedEntries = List.of();
                    deleteButton.setVisible(false);
                    deleteButton.setManaged(false);
                    monthlyStats.setAll(plan.monthlyStats());
                    summaryLabel.setText(String.format("本次任务共 %d 个文件（图片 %d / 视频 %d），总大小 %s；"
                                    + "跳过非目标类型 %d 个、超出时间范围 %d 个", plan.fileCount(), plan.imageCount(),
                            plan.videoCount(), formatSize(plan.totalSize()), plan.typeSkipped(), plan.rangeSkipped()));
                    if (plan.fileCount() == 0) {
                        currentPlan = null;
                        actionButton.setText("预览");
                        deleteSourceCheckBox.setSelected(false);
                        setBusy(false);
                        progressBar.setProgress(1);
                        statusLabel.setText("没有符合条件的文件");
                        return;
                    }
                    currentPlan = plan;
                    actionButton.setText("迁移");
                    setBusy(false);
                    progressBar.setProgress(1);
                    statusLabel.setText("预览完成");
                });
            } catch (Throwable ex) {
                Platform.runLater(() -> {
                    if (generation != planGeneration) {
                        setBusy(false);
                        return;
                    }
                    showAlert("预览失败", ex.getMessage() != null ? ex.getMessage() : ex.toString());
                    setBusy(false);
                    progressBar.setProgress(0);
                    statusLabel.setText("预览失败");
                });
            }
        });
    }

    private void startMigrate() {
        if (busy) {
            return;
        }
        String tgtText = targetDirField.getText().trim();
        if (tgtText.isEmpty()) {
            showAlert("错误", "请先选择目标文件夹");
            return;
        }
        IosMigrationPlan plan = currentPlan;
        if (plan == null || plan.files().isEmpty()) {
            showAlert("错误", "没有可迁移的文件，请先预览");
            return;
        }
        Path targetRoot;
        Path sourceDir;
        try {
            targetRoot = parsePath(tgtText, "目标文件夹");
            sourceDir = plan.sourceDir() != null ? plan.sourceDir() : parsePath(sourceDirField.getText().trim(),
                    "源文件夹");
            IosMigrationService.validateTargetDirectory(sourceDir, targetRoot);
        } catch (IllegalArgumentException e) {
            showAlert("错误", e.getMessage());
            return;
        }

        setBusy(true);
        progressBar.setProgress(0);
        statusLabel.setText("迁移中...");

        Consumer<Double> throttledProgress = throttleProgress(p -> Platform.runLater(() -> {
            progressBar.setProgress(p);
            statusLabel.setText(String.format("迁移中... %.0f%%", p * 100));
        }));

        startDaemonThread("ios-migration-copy", () -> {
            try {
                CopyResult result = service.copy(plan, targetRoot, throttledProgress);
                Platform.runLater(() -> {
                    // 迁移完成后清空预览计划并复位按钮为【预览】，防止误二次点击重复复制
                    currentPlan = null;
                    actionButton.setText("预览");
                    migratedEntries = List.copyOf(result.entries());
                    progressBar.setProgress(1);
                    if (migratedEntries.isEmpty()) {
                        deleteButton.setVisible(false);
                        deleteButton.setManaged(false);
                        deleteSourceCheckBox.setSelected(false);
                    } else {
                        deleteButton.setText("删除源文件 (" + migratedEntries.size() + ")");
                        deleteButton.setVisible(true);
                        deleteButton.setManaged(true);
                    }
                    setBusy(false);
                    statusLabel.setText(
                            "迁移完成: " + migratedEntries.size() + " 个文件, " + formatSize(result.copiedSize()) + (
                                    result.failures().isEmpty() ? "" : ", 失败 " + result.failures().size() + " 个"));
                    if (!result.failures().isEmpty()) {
                        showAlert("部分文件迁移失败", String.join("\n", result.failures()));
                    }
                });
            } catch (Throwable ex) {
                Platform.runLater(() -> {
                    showAlert("迁移失败", ex.getMessage() != null ? ex.getMessage() : ex.toString());
                    setBusy(false);
                    progressBar.setProgress(0);
                    statusLabel.setText("迁移失败");
                });
            }
        });
    }

    private void refreshDeleteButton() {
        deleteButton.setDisable(busy || !deleteSourceCheckBox.isSelected() || migratedEntries.isEmpty());
    }

    private void startDelete() {
        if (busy) {
            return;
        }
        if (migratedEntries.isEmpty()) {
            showAlert("错误", "没有可删除的源文件");
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        Window owner = getScene() != null ? getScene().getWindow() : null;
        if (owner != null) {
            confirm.initOwner(owner);
        }
        confirm.setTitle("确认删除源文件");
        confirm.setHeaderText("将删除本次迁移的 " + migratedEntries.size() + " 个源文件");
        confirm.setContentText(
                "删除前会逐个校验对应目标文件是否存在及大小是否一致，任一不通过则整体终止、不会删除任何文件。");
        Optional<ButtonType> choice = confirm.showAndWait();
        if (choice.isPresent() && choice.get() == ButtonType.OK) {
            doDelete();
        }
    }

    private void doDelete() {
        if (busy || migratedEntries.isEmpty()) {
            return;
        }
        final List<MigrationEntry> snapshot = List.copyOf(migratedEntries);
        setBusy(true);
        statusLabel.setText("删除中...");

        startDaemonThread("ios-migration-delete", () -> {
            try {
                DeleteResult result = service.deleteSources(snapshot);
                Platform.runLater(() -> {
                    progressBar.setProgress(1);
                    if (result.aborted()) {
                        showAlert("已终止删除",
                                "以下源文件对应的目标文件校验未通过，本次未删除任何文件：\n" + String.join("\n",
                                        result.missingTargets()));
                        statusLabel.setText("删除已终止");
                    } else {
                        migratedEntries = List.copyOf(result.remainingEntries());
                        currentPlan = null;
                        actionButton.setText("预览");
                        summaryLabel.setText("");
                        monthlyStats.clear();
                        if (migratedEntries.isEmpty()) {
                            deleteButton.setVisible(false);
                            deleteButton.setManaged(false);
                            deleteSourceCheckBox.setSelected(false);
                        } else {
                            deleteButton.setText("删除源文件 (" + migratedEntries.size() + ")");
                            deleteButton.setVisible(true);
                            deleteButton.setManaged(true);
                        }
                        statusLabel.setText(
                                "已删除 " + result.deleted() + " 个源文件" + (result.failures().isEmpty() ? "" :
                                        ", 失败 " + result.failures().size() + " 个"));
                        if (!result.failures().isEmpty()) {
                            showAlert("部分源文件删除失败", String.join("\n", result.failures()));
                        }
                    }
                    setBusy(false);
                });
            } catch (Throwable ex) {
                Platform.runLater(() -> {
                    showAlert("删除失败", ex.getMessage() != null ? ex.getMessage() : ex.toString());
                    progressBar.setProgress(0);
                    statusLabel.setText("删除失败");
                    setBusy(false);
                });
            }
        });
    }

    /**
     * 对后台高频进度回调按时间窗口节流（至少间隔 50ms 或到达 1.0 时投递），防止大量事件涌入 FX 线程。
     */
    private static Consumer<Double> throttleProgress(Consumer<Double> delegate) {
        AtomicLong lastEmitNanos = new AtomicLong(0L);
        return progress -> {
            long now = System.nanoTime();
            long prev = lastEmitNanos.get();
            if (progress >= 1.0 || prev == 0L || now - prev >= PROGRESS_THROTTLE_NANOS) {
                if (progress >= 1.0 || lastEmitNanos.compareAndSet(prev, now)) {
                    delegate.accept(progress);
                }
            }
        };
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024) {
            return String.format("%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format("%.1f MB", bytes / (1024.0 * 1024));
        }
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }
}
