package org.packettranslater.desktop;

import io.qt.core.QCoreApplication;
import io.qt.gui.QFont;
import io.qt.widgets.QApplication;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class QtDesktop {
    private QtDesktop() {}

    public static int run() {
        try {
            initialize();
            try {
                ConverterWindow window = new ConverterWindow();
                window.show();
                return QApplication.exec();
            } finally {
                QApplication.shutdown();
            }
        } catch (IOException | LinkageError | RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            System.err.println("无法启动 Qt 界面：" + message);
            System.err.println("请使用包含 Qt 运行库的安装包，或将 QT_HOME 指向 Qt 6.8 的安装目录。");
            return 1;
        }
    }

    static void initialize() throws IOException {
        Path home = runtimeHome();
        if (home != null) {
            Path libraries = Files.isDirectory(home.resolve("bin")) && Files.exists(home.resolve("bin/Qt6Core.dll"))
                    ? home.resolve("bin") : home.resolve("lib");
            if (!Files.isDirectory(libraries)) {
                throw new IOException("找不到 Qt 运行库目录 " + libraries);
            }
            if (System.getProperty("io.qt.library-path-override") == null) {
                System.setProperty("io.qt.library-path-override", libraries.toString());
            }
            Path plugins = home.resolve("plugins");
            if (Files.isDirectory(plugins.resolve("platforms"))) {
                // Register the path directly so QtJambi does not have to encode it into argv.
                QCoreApplication.addLibraryPath(plugins.toString());
            }
        }
        String style;
        try (InputStream input = QtDesktop.class.getResourceAsStream("/desktop/window.qss")) {
            if (input == null) {
                throw new IOException("找不到界面样式");
            }
            style = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        QApplication application = QApplication.initialize("PacketTranslater", new String[0]);
        QApplication.setStyle("Fusion");
        QFont font = new QFont();
        font.setFamilies(List.of("Segoe UI", "Microsoft YaHei UI", "Noto Sans CJK SC", "sans-serif"));
        font.setPointSize(10);
        QApplication.setFont(font);
        application.setStyleSheet(style);
    }

    private static Path runtimeHome() {
        String configured = System.getProperty("packettranslater.qtHome");
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured).toAbsolutePath().normalize();
        }
        try {
            Path code = Path.of(QtDesktop.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isRegularFile(code)) {
                Path bundled = code.getParent().resolveSibling("qt");
                if (Files.isDirectory(bundled)) {
                    return bundled;
                }
            }
        } catch (URISyntaxException ignored) {
            // QtJambi can still use libraries available through the platform loader.
        }
        String environment = System.getenv("QT_HOME");
        return environment == null || environment.isBlank() ? null : Path.of(environment).toAbsolutePath().normalize();
    }
}
