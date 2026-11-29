package org.packettranslater.desktop;

import io.qt.core.QMetaObject;
import io.qt.core.QSettings;
import io.qt.core.QTimer;
import io.qt.core.QUrl;
import io.qt.core.Qt;
import io.qt.gui.QCloseEvent;
import io.qt.gui.QDesktopServices;
import io.qt.gui.QDragEnterEvent;
import io.qt.gui.QDropEvent;
import io.qt.widgets.QComboBox;
import io.qt.widgets.QFileDialog;
import io.qt.widgets.QFrame;
import io.qt.widgets.QGridLayout;
import io.qt.widgets.QHBoxLayout;
import io.qt.widgets.QLabel;
import io.qt.widgets.QLineEdit;
import io.qt.widgets.QPlainTextEdit;
import io.qt.widgets.QProgressBar;
import io.qt.widgets.QPushButton;
import io.qt.widgets.QSpinBox;
import io.qt.widgets.QVBoxLayout;
import io.qt.widgets.QWidget;
import org.packettranslater.core.BatchConverter;
import org.packettranslater.core.ConversionReport;
import org.packettranslater.core.PackConverter;
import org.packettranslater.core.Versions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

final class ConverterWindow extends QWidget {
    private static final String PARALLELISM_SETTING = "batch/parallelism";

    private final QFrame form = new QFrame(this);
    private final QLineEdit source = new QLineEdit(form);
    private final QLineEdit output = new QLineEdit(form);
    private final QLabel outputCaption = labelFor("输出路径", output);
    private final QPushButton clearSources = new QPushButton("清空", form);
    private final QComboBox from = new QComboBox(form);
    private final QComboBox to = new QComboBox(form);
    private final QComboBox format = new QComboBox(form);
    private final QWidget parallelOptions = new QWidget(form);
    private final QSpinBox parallelism = new QSpinBox(parallelOptions);
    private final QLabel status = label("等待选择源资源包", "status");
    private final QProgressBar progress = new QProgressBar(this);
    private final QPushButton locate = new QPushButton("打开输出位置", this);
    private final QPushButton convert = new QPushButton("开始转换", this);
    private final QPushButton detailsButton = new QPushButton("转换详情", this);
    private final QPlainTextEdit details = new QPlainTextEdit(this);
    private List<Path> selectedSources = List.of();
    private boolean busy;
    private Path result;

    ConverterWindow() {
        setObjectName("window");
        setWindowTitle("PacketTranslater");
        setMinimumWidth(620);
        setAcceptDrops(true);

        QVBoxLayout layout = new QVBoxLayout(this);
        layout.setContentsMargins(28, 26, 28, 24);
        layout.setSpacing(16);
        QVBoxLayout heading = new QVBoxLayout();
        heading.setSpacing(4);
        heading.addWidget(label("资源包转换", "title"));
        heading.addWidget(label("Minecraft Java Edition", "subtitle"));
        layout.addLayout(heading);

        configureFields();
        layout.addWidget(form);
        status.setWordWrap(true);
        status.setTextFormat(Qt.TextFormat.PlainText);
        progress.setObjectName("progress");
        progress.setRange(0, 0);
        progress.setTextVisible(false);
        progress.hide();
        layout.addWidget(progress);

        convert.setObjectName("primary");
        convert.setEnabled(false);
        locate.hide();
        locate.clicked.connect(this::openOutput);
        convert.clicked.connect(this::start);
        QHBoxLayout actions = new QHBoxLayout();
        actions.setSpacing(8);
        actions.addWidget(status, 1);
        actions.addWidget(locate);
        actions.addWidget(convert);
        layout.addLayout(actions);

        detailsButton.setObjectName("detailsButton");
        detailsButton.setCheckable(true);
        detailsButton.hide();
        detailsButton.toggled.connect(this::showDetails);
        layout.addWidget(detailsButton, 0, Qt.AlignmentFlag.AlignLeft);
        details.setReadOnly(true);
        details.setMaximumHeight(160);
        details.setAccessibleName("转换报告");
        details.hide();
        layout.addWidget(details);
        layout.addStretch();
        resize(720, 460);
    }

    private void configureFields() {
        form.setObjectName("form");
        QGridLayout fields = new QGridLayout(form);
        fields.setContentsMargins(20, 16, 20, 18);
        fields.setHorizontalSpacing(12);
        fields.setVerticalSpacing(8);
        for (int column = 0; column < 3; column++) {
            fields.setColumnStretch(column, 1);
        }

        source.setObjectName("source");
        source.setClearButtonEnabled(true);
        source.setAcceptDrops(false);
        source.setPlaceholderText("选择或拖入一个或多个源包");
        output.setObjectName("output");
        output.setClearButtonEnabled(true);
        output.setAcceptDrops(false);
        output.setPlaceholderText("默认保存到源包旁");

        QPushButton browse = new QPushButton(form);
        browse.setObjectName("browseSources");
        browse.setText("选择源包");
        browse.clicked.connect(this::selectSources);
        clearSources.hide();
        clearSources.clicked.connect(() -> setSources(List.of()));
        QHBoxLayout sourceActions = new QHBoxLayout();
        sourceActions.setSpacing(8);
        sourceActions.addWidget(clearSources);
        sourceActions.addWidget(browse);

        from.addItem("自动识别");
        from.setObjectName("from");
        to.setObjectName("to");
        Versions.ALL.forEach(profile -> {
            from.addItem(profile.id());
            to.addItem(profile.id());
        });
        to.setCurrentText(Versions.DEFAULT_TARGET);
        format.setObjectName("format");
        format.addItem("ZIP 文件");
        format.addItem("文件夹");
        QPushButton save = new QPushButton("选择位置…", form);
        save.clicked.connect(this::selectOutput);

        fields.addWidget(labelFor("源资源包", source), 0, 0, 1, 2);
        fields.addWidget(source, 1, 0, 1, 3);
        fields.addLayout(sourceActions, 1, 3);
        fields.addWidget(labelFor("源版本", from), 2, 0);
        fields.addWidget(labelFor("目标版本", to), 2, 1);
        fields.addWidget(labelFor("输出格式", format), 2, 2, 1, 2);
        fields.addWidget(from, 3, 0);
        fields.addWidget(to, 3, 1);
        fields.addWidget(format, 3, 2, 1, 2);
        fields.addWidget(outputCaption, 4, 0, 1, 2);
        fields.addWidget(output, 5, 0, 1, 3);
        fields.addWidget(save, 5, 3);
        configureParallelism();
        fields.addWidget(parallelOptions, 6, 0, 1, 4);

        QWidget.setTabOrder(source, clearSources, browse, from, to, format, output, save, parallelism, convert, locate,
                detailsButton);
        source.textChanged.connect(this::refreshFields);
        source.textChanged.connect(source::setToolTip);
        output.textChanged.connect(output::setToolTip);
        to.currentTextChanged.connect(this::refreshFields);
        format.currentIndexChanged.connect(this::refreshFields);
        source.returnPressed.connect(this::start);
        output.returnPressed.connect(this::start);
    }

    private void configureParallelism() {
        int processors = Runtime.getRuntime().availableProcessors();
        int defaultWorkers = Math.min(2, processors);
        QSettings settings = new QSettings(QSettings.Format.IniFormat, QSettings.Scope.UserScope,
                "PacketTranslater", "PacketTranslater", this);
        Object saved = settings.value(PARALLELISM_SETTING, defaultWorkers);
        int preferred;
        try {
            preferred = Integer.parseInt(String.valueOf(saved));
        } catch (NumberFormatException e) {
            preferred = defaultWorkers;
        }
        parallelism.setObjectName("parallelism");
        parallelism.setRange(1, Math.max(2, processors));
        parallelism.setValue(preferred);
        parallelism.setSuffix(" 个源包");
        parallelism.setToolTip("设为 1 时按顺序转换");
        parallelism.setMinimumWidth(125);
        parallelism.valueChanged.connect(value -> settings.setValue(PARALLELISM_SETTING, value));

        QHBoxLayout controls = new QHBoxLayout(parallelOptions);
        controls.setContentsMargins(0, 4, 0, 0);
        controls.addWidget(labelFor("同时转换", parallelism));
        controls.addWidget(parallelism);
        controls.addStretch();
        parallelOptions.hide();
    }

    private QLabel label(String text, String name) {
        QLabel label = new QLabel(text, this);
        label.setObjectName(name);
        return label;
    }

    private QLabel labelFor(String text, QWidget field) {
        QLabel caption = label(text, "fieldLabel");
        caption.setBuddy(field);
        field.setAccessibleName(text);
        return caption;
    }

    private void selectSources() {
        Path directory = null;
        try {
            List<Path> inputs = sourcePaths();
            if (!inputs.isEmpty()) {
                directory = inputs.get(0).toAbsolutePath().getParent();
            }
        } catch (IllegalArgumentException ignored) {
            // An invalid manually entered path falls back to the dialog's default folder.
        }
        SourcePackDialog picker = new SourcePackDialog(this, directory);
        try {
            if (picker.exec() == SourcePackDialog.DialogCode.Accepted.value()) {
                List<Path> paths = picker.selectedSources();
                if (!paths.isEmpty()) {
                    setSources(paths);
                }
            }
        } finally {
            picker.dispose();
        }
    }

    private void setSources(List<Path> paths) {
        List<Path> normalized = paths.stream().map(path -> path.toAbsolutePath().normalize()).distinct().toList();
        boolean multiple = normalized.size() > 1;
        selectedSources = multiple ? normalized : List.of();
        output.clear();
        source.setReadOnly(multiple);
        clearSources.setVisible(multiple);
        source.setText(multiple ? "已选 " + normalized.size() + " 个源包"
                : normalized.isEmpty() ? "" : normalized.get(0).toString());
        source.setToolTip(normalized.stream().map(Path::toString).collect(Collectors.joining("\n")));
        result = null;
        locate.hide();
        detailsButton.setChecked(false);
        detailsButton.hide();
        refreshFields();
        showStatus(normalized.isEmpty() ? "等待选择源资源包" : "", "neutral");
    }

    private void selectOutput() {
        try {
            if (!selectedSources.isEmpty()) {
                Path first = selectedSources.get(0);
                Path parent = first.getParent() == null ? first : first.getParent();
                String start = output.text().isBlank() ? parent.toString() : output.text();
                String destination = QFileDialog.getExistingDirectory(this, "选择批量输出目录", start);
                if (destination != null && !destination.isEmpty()) {
                    output.setText(destination);
                }
                return;
            }
            Path suggestion = suggestedOutput();
            if (folderOutput()) {
                String start = suggestion == null ? "" : suggestion.getParent().toString();
                String parent = QFileDialog.getExistingDirectory(this, "选择输出文件夹的保存位置", start);
                if (parent != null && !parent.isEmpty()) {
                    String name = suggestion == null ? "converted-pack" : suggestion.getFileName().toString();
                    output.setText(Path.of(parent).resolve(name).toString());
                }
            } else {
                String initial = suggestion == null ? "" : suggestion.toString();
                String file = QFileDialog.getSaveFileName(this, "保存 ZIP 资源包", initial, "ZIP 资源包 (*.zip)",
                        QFileDialog.Option.DontConfirmOverwrite).result;
                if (file != null && !file.isEmpty()) {
                    output.setText(file);
                }
            }
        } catch (IllegalArgumentException e) {
            showStatus("路径无效：" + e.getMessage(), "error");
        }
    }

    private void refreshFields() {
        convert.setEnabled(!busy && !source.text().isBlank());
        boolean multiple = !selectedSources.isEmpty();
        parallelOptions.setVisible(multiple);
        outputCaption.setText(multiple ? "输出目录" : "输出路径");
        output.setAccessibleName(outputCaption.text());
        try {
            Path suggestion = multiple ? null : suggestedOutput();
            output.setPlaceholderText(multiple ? "留空时各自保存到源包旁"
                    : suggestion == null ? "默认保存到源包旁" : suggestion.toString());
            if (output.text().isBlank()) {
                output.setToolTip(output.placeholderText());
            }
        } catch (IllegalArgumentException e) {
            output.setPlaceholderText("默认保存到源包旁");
        }
    }

    private List<Path> sourcePaths() {
        if (!selectedSources.isEmpty()) {
            return selectedSources;
        }
        return source.text().isBlank() ? List.of() : List.of(Path.of(source.text().strip()));
    }

    private Path suggestedOutput() {
        return source.text().isBlank() ? null
                : PackConverter.suggestOutput(Path.of(source.text().strip()), to.currentText(), folderOutput());
    }

    private boolean folderOutput() {
        return format.currentIndex() == 1;
    }

    private void start() {
        if (busy || source.text().isBlank()) {
            return;
        }
        List<Path> inputs;
        Path destination;
        Versions.Profile target = Versions.get(to.currentText());
        try {
            inputs = sourcePaths();
            destination = output.text().isBlank() ? null : Path.of(output.text().strip());
            if (inputs.size() > 1 && destination != null && Files.exists(destination) && !Files.isDirectory(destination)) {
                showStatus("批量转换的输出位置必须是目录。", "error");
                return;
            }
        } catch (IllegalArgumentException e) {
            showStatus("路径无效：" + e.getMessage(), "error");
            return;
        }
        Versions.Profile original = from.currentIndex() == 0 ? null : Versions.get(from.currentText());
        var options = new PackConverter.Options(original, target, folderOutput(), true, true, null, null);
        result = null;
        locate.hide();
        detailsButton.setChecked(false);
        detailsButton.hide();
        progress.setRange(0, inputs.size() > 1 ? inputs.size() : 0);
        progress.setValue(0);
        int workers = parallelism.value();
        setBusy(true);
        showStatus("正在准备转换…", "neutral");

        new Thread(() -> {
            try {
                List<BatchConverter.Item> results = BatchConverter.convert(inputs, destination, options, workers,
                        update -> onUi(() -> updateProgress(update)));
                onUi(() -> complete(results));
            } catch (RuntimeException e) {
                onUi(() -> {
                    setBusy(false);
                    showStatus("转换失败：" + e.getMessage(), "error");
                });
            }
        }, "resource-pack-conversion").start();
    }

    private void updateProgress(BatchConverter.Progress update) {
        if (update.total() > 1) {
            progress.setValue(update.completed());
            showStatus("已处理 %d / %d 个源包".formatted(update.completed(), update.total()), "neutral");
        } else if (update.completed() == 0) {
            showStatus(update.stage(), "neutral");
        }
    }

    private void onUi(QMetaObject.Slot0 callback) {
        QTimer.singleShot(0, this, callback);
    }

    private void complete(List<BatchConverter.Item> results) {
        boolean multiple = results.size() > 1;
        List<Path> outputs = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        int warnings = 0;
        for (BatchConverter.Item item : results) {
            if (multiple || item.report() == null) {
                if (!lines.isEmpty()) {
                    lines.add("");
                }
                lines.add("源包：" + item.source());
            }
            ConversionReport report = item.report();
            if (report == null) {
                lines.add("转换失败：" + item.error());
            } else {
                lines.addAll(report.lines());
                outputs.add(Path.of(report.output()));
                warnings += report.warningCount();
            }
        }
        details.setPlainText(String.join("\n", lines));
        detailsButton.show();
        if (!outputs.isEmpty()) {
            Path first = outputs.get(0);
            result = multiple || !Files.isDirectory(first) ? first.getParent() : first;
            boolean separateLocations = outputs.stream().map(Path::getParent).distinct().count() > 1;
            locate.setText(separateLocations ? "打开首个输出位置" : "打开输出位置");
            locate.show();
        }
        setBusy(false);
        int failures = results.size() - outputs.size();
        if (multiple) {
            showStatus("批量转换完成，成功 %d 个，失败 %d 个".formatted(outputs.size(), failures),
                    failures == 0 ? "success" : "error");
        } else if (failures > 0) {
            showStatus("转换失败：" + results.get(0).error(), "error");
        } else {
            showStatus(warnings == 0 ? "转换完成" : "转换完成，有 " + warnings + " 条提示", "success");
        }
    }

    private void setBusy(boolean running) {
        busy = running;
        form.setEnabled(!busy);
        progress.setVisible(busy);
        convert.setText(busy ? "转换中…" : "开始转换");
        refreshFields();
    }

    private void showStatus(String text, String state) {
        status.setText(text);
        if (!state.equals(status.property("state"))) {
            status.setProperty("state", state);
            status.style().unpolish(status);
            status.style().polish(status);
        }
    }

    private void showDetails(boolean expanded) {
        details.setVisible(expanded);
        detailsButton.setText(expanded ? "收起详情" : "转换详情");
        if (expanded && height() < 590) {
            resize(width(), 590);
        }
    }

    private void openOutput() {
        if (result != null && !QDesktopServices.openUrl(QUrl.fromLocalFile(result.toString()))) {
            showStatus("无法打开输出位置", "error");
        }
    }

    @Override
    protected void closeEvent(QCloseEvent event) {
        if (busy) {
            event.ignore();
        } else {
            super.closeEvent(event);
        }
    }

    @Override
    protected void dragEnterEvent(QDragEnterEvent event) {
        if (canDrop(event)) {
            event.acceptProposedAction();
        }
    }

    @Override
    protected void dropEvent(QDropEvent event) {
        if (canDrop(event)) {
            setSources(event.mimeData().urls().stream().map(QUrl::toLocalFile).map(Path::of).toList());
            event.acceptProposedAction();
        }
    }

    private boolean canDrop(QDropEvent event) {
        var urls = event.mimeData().urls();
        return !busy && !urls.isEmpty() && urls.stream().allMatch(QUrl::isLocalFile);
    }
}
