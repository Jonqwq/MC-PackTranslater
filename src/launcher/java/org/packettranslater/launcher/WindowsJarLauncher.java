package org.packettranslater.launcher;

import java.awt.BorderLayout;
import java.awt.Button;
import java.awt.Dialog;
import java.awt.EventQueue;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Panel;
import java.awt.TextArea;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Java 8 entry point for Windows installations whose JAR association still uses an old JVM. */
public final class WindowsJarLauncher {
    private static final String PAYLOAD = "payload/";

    private WindowsJarLauncher() {}

    public static void main(String[] args) {
        boolean desktop = args.length == 0;
        int status;
        try {
            status = launch(args, desktop);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            reportFailure("启动已中断。", desktop);
            status = 1;
        } catch (IOException | URISyntaxException | RuntimeException e) {
            reportFailure(e.getMessage() == null ? e.toString() : e.getMessage(), desktop);
            status = 1;
        }
        if (status != 0) {
            System.exit(status);
        }
    }

    private static int launch(String[] args, boolean desktop) throws IOException, URISyntaxException, InterruptedException {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows")) {
            throw new IOException("这个可执行 JAR 适用于 Windows x64。");
        }
        Path work = Files.createTempDirectory("PacketTranslater-");
        try {
            Path javaBin = WindowsJava.findBin(work.resolve("java-probe.log"));
            unpack(work);
            List<String> command = new ArrayList<>(Arrays.asList(
                    javaBin.resolve(desktop ? "javaw.exe" : "java.exe").toString(),
                    "--enable-native-access=ALL-UNNAMED",
                    "-Dpackettranslater.qtHome=" + work.resolve("qt"),
                    "-cp", work.resolve("lib").resolve("*").toString(),
                    "org.packettranslater.Main"
            ));
            command.addAll(Arrays.asList(args));
            ProcessBuilder builder = new ProcessBuilder(command);
            Path log = work.resolve("startup.log");
            if (desktop) {
                builder.redirectErrorStream(true).redirectOutput(log.toFile());
            } else {
                builder.inheritIO();
            }
            Process application = builder.start();
            try {
                int status = application.waitFor();
                if (desktop && status != 0) {
                    reportFailure(startupError(log, status), true);
                }
                return status;
            } finally {
                if (application.isAlive()) {
                    application.destroyForcibly().waitFor();
                }
            }
        } finally {
            cleanUp(work);
        }
    }

    private static void unpack(Path work) throws IOException, URISyntaxException {
        Path self = Paths.get(WindowsJarLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (JarFile archive = new JarFile(self.toFile())) {
            Enumeration<JarEntry> entries = archive.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !(name.startsWith("payload/lib/") || name.startsWith("payload/qt/"))) {
                    continue;
                }
                String relative = name.substring(PAYLOAD.length());
                Path subtree = work.resolve(relative.substring(0, relative.indexOf('/')));
                Path output = work.resolve(relative).normalize();
                if (relative.indexOf('\\') >= 0 || relative.indexOf(':') >= 0
                        || output.equals(subtree) || !output.startsWith(subtree)) {
                    throw new IOException("JAR 中包含无效的运行库路径：" + name);
                }
                Files.createDirectories(output.getParent());
                try (InputStream input = archive.getInputStream(entry)) {
                    Files.copy(input, output);
                }
            }
        }
    }

    private static String startupError(Path log, int status) throws IOException {
        byte[] details = new byte[4096];
        try (InputStream input = Files.newInputStream(log)) {
            int size = input.read(details);
            String text = size <= 0 ? "" : new String(details, 0, size, StandardCharsets.UTF_8).trim();
            return "PacketTranslater 退出，退出码为 " + status + "。"
                    + (text.isEmpty() ? "" : "\n\n" + text);
        }
    }

    private static void reportFailure(String message, boolean desktop) {
        System.err.println("PacketTranslater 启动失败：" + message);
        if (!desktop || GraphicsEnvironment.isHeadless()) {
            return;
        }
        try {
            EventQueue.invokeAndWait(() -> {
                Dialog dialog = new Dialog((Frame) null, "PacketTranslater 启动失败", true);
                TextArea details = new TextArea(message, 7, 56, TextArea.SCROLLBARS_VERTICAL_ONLY);
                details.setEditable(false);
                dialog.add(details, BorderLayout.CENTER);

                Button close = new Button("关闭");
                close.addActionListener(event -> dialog.dispose());
                Panel actions = new Panel();
                actions.add(close);
                dialog.add(actions, BorderLayout.SOUTH);
                dialog.addWindowListener(new WindowAdapter() {
                    @Override
                    public void windowClosing(WindowEvent event) {
                        dialog.dispose();
                    }
                });
                dialog.pack();
                dialog.setLocationRelativeTo(null);
                dialog.setVisible(true);
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException e) {
            System.err.println(e.getCause());
        }
    }

    private static void cleanUp(Path work) {
        try (Stream<Path> paths = Files.walk(work)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    path.toFile().deleteOnExit();
                }
            }
        } catch (IOException e) {
            System.err.println("无法清理临时目录：" + work);
        }
    }
}
