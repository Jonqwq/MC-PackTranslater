package org.packettranslater.desktop;

import io.qt.core.QDir;
import io.qt.core.QStandardPaths;
import io.qt.core.Qt;
import io.qt.gui.QFileSystemModel;
import io.qt.widgets.QAbstractItemView;
import io.qt.widgets.QDialog;
import io.qt.widgets.QHBoxLayout;
import io.qt.widgets.QLabel;
import io.qt.widgets.QLineEdit;
import io.qt.widgets.QPushButton;
import io.qt.widgets.QTreeView;
import io.qt.widgets.QVBoxLayout;
import io.qt.widgets.QWidget;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

final class SourcePackDialog extends QDialog {
    private final QFileSystemModel files = new QFileSystemModel(this);
    private final QTreeView tree = new QTreeView(this);
    private final QLineEdit directory = new QLineEdit(this);
    private final QPushButton up = new QPushButton("上一级", this);
    private final QPushButton choose = new QPushButton("加入转换", this);
    private final QLabel hint = new QLabel(this);
    private Path currentDirectory;

    SourcePackDialog(QWidget parent, Path initialDirectory) {
        super(parent);
        setObjectName("sourcePicker");
        setWindowTitle("选择源资源包");
        resize(620, 460);

        files.setReadOnly(true);
        files.setFilter(QDir.Filter.AllDirs, QDir.Filter.Files, QDir.Filter.NoDotAndDotDot);
        files.setNameFilters(List.of("*.zip", "*.ZIP"));
        files.setNameFilterDisables(false);
        tree.setObjectName("sourceTree");
        tree.setAccessibleName("资源包和文件夹");
        tree.setModel(files);
        tree.setHeaderHidden(true);
        for (int column = 1; column < files.columnCount(); column++) {
            tree.hideColumn(column);
        }
        tree.setSelectionMode(QAbstractItemView.SelectionMode.ExtendedSelection);
        tree.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows);
        tree.setUniformRowHeights(true);
        tree.selectionModel().selectionChanged.connect(this::updateSelection);
        tree.doubleClicked.connect(index -> {
            if (files.isDir(index)) {
                navigate(Path.of(files.filePath(index)));
            } else if (!selectedSources().isEmpty()) {
                accept();
            }
        });

        up.clicked.connect(() -> navigate(currentDirectory.getParent()));
        directory.setAccessibleName("当前目录");
        directory.returnPressed.connect(this::navigateToText);
        QHBoxLayout location = new QHBoxLayout();
        location.addWidget(up);
        location.addWidget(directory, 1);

        hint.setObjectName("pickerHint");
        hint.setWordWrap(true);
        hint.setTextFormat(Qt.TextFormat.PlainText);
        QPushButton cancel = new QPushButton("取消", this);
        cancel.clicked.connect(this::reject);
        choose.setObjectName("primary");
        choose.clicked.connect(this::accept);
        QHBoxLayout actions = new QHBoxLayout();
        actions.addWidget(hint, 1);
        actions.addWidget(cancel);
        actions.addWidget(choose);

        QVBoxLayout layout = new QVBoxLayout(this);
        layout.setContentsMargins(20, 20, 20, 20);
        layout.setSpacing(12);
        layout.addLayout(location);
        layout.addWidget(tree, 1);
        layout.addLayout(actions);

        String desktop = QStandardPaths.writableLocation(QStandardPaths.StandardLocation.DesktopLocation);
        if (initialDirectory != null && Files.isDirectory(initialDirectory)) {
            navigate(initialDirectory);
        } else {
            Path fallback = desktop.isBlank() ? Path.of(QDir.homePath()) : Path.of(desktop);
            navigate(Files.isDirectory(fallback) ? fallback : Path.of(QDir.homePath()));
        }
    }

    List<Path> selectedSources() {
        return tree.selectionModel().selectedRows().stream()
                .map(files::filePath).map(Path::of).toList();
    }

    private void navigateToText() {
        try {
            navigate(Path.of(directory.text().strip()));
        } catch (InvalidPathException e) {
            hint.setText("请输入有效的目录路径。");
        }
    }

    private void navigate(Path path) {
        if (path == null || !Files.isDirectory(path)) {
            hint.setText("找不到该目录。");
            return;
        }
        currentDirectory = path.toAbsolutePath().normalize();
        directory.setText(currentDirectory.toString());
        directory.setToolTip(currentDirectory.toString());
        up.setEnabled(currentDirectory.getParent() != null);
        tree.clearSelection();
        tree.setRootIndex(files.setRootPath(QDir.fromNativeSeparators(currentDirectory.toString())));
        updateSelection();
    }

    private void updateSelection() {
        int count = tree.selectionModel().selectedRows().size();
        choose.setEnabled(count > 0);
        hint.setText(count == 0 ? "按 Ctrl 或 Shift 多选 ZIP 和文件夹。" : "已选择 " + count + " 个源包");
    }
}
