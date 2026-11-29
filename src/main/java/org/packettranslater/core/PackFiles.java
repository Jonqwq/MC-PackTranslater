package org.packettranslater.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

final class PackFiles {
    private static final long MAX_UNPACKED_BYTES = 8L * 1024 * 1024 * 1024;
    private static final Pattern DEVICE_NAME = Pattern.compile("(?i)(?:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?:\\..*)?");

    private PackFiles() {}

    static List<Path> files(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (var entries = Files.walk(root)) {
            return entries.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
        }
    }

    static String relative(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    static boolean copyMissing(Path from, Path to) throws IOException {
        if (!Files.isRegularFile(from) || Files.exists(to)) {
            return false;
        }
        Files.createDirectories(to.getParent());
        Files.copy(from, to);
        return true;
    }

    static void copyTextureMeta(Path from, Path to) throws IOException {
        copyMissing(from.resolveSibling(from.getFileName() + ".mcmeta"), to.resolveSibling(to.getFileName() + ".mcmeta"));
    }

    static void backup(Path root, Path file) throws IOException {
        copyMissing(file, root.resolve("fastpack/original-assets").resolve(root.relativize(file)));
    }

    static Path unpack(Path source, Path staging) throws IOException {
        Files.createDirectories(staging);
        if (Files.isDirectory(source)) {
            for (Path file : files(source)) {
                copyMissing(file, staging.resolve(source.relativize(file)));
            }
        } else {
            unzip(source, staging);
        }
        if (packRoot(staging)) {
            return staging;
        }
        try (var paths = Files.walk(staging)) {
            List<Path> roots = paths.filter(Files::isDirectory).filter(PackFiles::packRoot)
                    .filter(path -> !relative(staging, path).startsWith("__MACOSX/"))
                    .sorted(Comparator.comparingInt(Path::getNameCount).thenComparing(Path::toString)).toList();
            if (roots.isEmpty()) {
                throw new IOException("没有找到包含 pack.mcmeta 或 assets 的资源包目录");
            }
            Path first = roots.get(0);
            if (roots.stream().anyMatch(path -> path.getNameCount() == first.getNameCount() && !path.equals(first))) {
                throw new IOException("输入包含多个资源包，请分别转换");
            }
            return first;
        }
    }

    private static boolean packRoot(Path path) {
        return Files.isRegularFile(path.resolve("pack.mcmeta")) || Files.isDirectory(path.resolve("assets"));
    }

    private static void unzip(Path source, Path staging) throws IOException {
        try (ZipFile zip = new ZipFile(source.toFile(), Charset.forName("CP437"))) {
            var entries = zip.entries();
            int count = 0;
            long bytes = 0;
            byte[] buffer = new byte[64 * 1024];
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (++count > 250_000) {
                    throw new IOException("ZIP 条目数量超过 250,000");
                }
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/") || name.indexOf(':') >= 0) {
                    throw new IOException("ZIP 包含非法路径：" + name);
                }
                for (String component : name.split("/")) {
                    if (component.isEmpty() || component.endsWith(".") || component.endsWith(" ")
                            || DEVICE_NAME.matcher(component).matches()) {
                        throw new IOException("ZIP 包含非法路径：" + name);
                    }
                }
                Path output = staging.resolve(name).normalize();
                if (!output.startsWith(staging) || output.equals(staging)) {
                    throw new IOException("ZIP 包含非法路径：" + name);
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(output);
                    continue;
                }
                if (Files.exists(output)) {
                    throw new IOException("ZIP 包含重复路径：" + name);
                }
                Files.createDirectories(output.getParent());
                try (InputStream input = zip.getInputStream(entry); OutputStream stream = Files.newOutputStream(output)) {
                    int length;
                    while ((length = input.read(buffer)) != -1) {
                        bytes += length;
                        if (bytes > MAX_UNPACKED_BYTES) {
                            throw new IOException("ZIP 解压大小超过 8 GiB");
                        }
                        stream.write(buffer, 0, length);
                    }
                }
            }
        }
    }

    static Path validateOutput(Path source, Path requested) throws IOException {
        return validateOutput(Files.isDirectory(source) ? List.of(source.toRealPath()) : List.of(), requested);
    }

    static Path validateOutput(List<Path> sourceDirectories, Path requested) throws IOException {
        Path destination = requested.toAbsolutePath().normalize();
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("输出路径已存在：" + destination);
        }
        if (destination.getParent() == null) {
            throw new IOException("输出目录不可用：" + destination);
        }
        Path realDestination = resolveDirectory(destination.getParent()).resolve(destination.getFileName());
        for (Path directory : sourceDirectories) {
            if (realDestination.startsWith(directory)) {
                throw new IOException("输出路径位于所选源包内：" + realDestination);
            }
        }
        return realDestination;
    }

    static Path resolveDirectory(Path requested) throws IOException {
        Path destination = requested.toAbsolutePath().normalize();
        List<Path> missing = new ArrayList<>();
        Path ancestor = destination;
        while (ancestor != null && !Files.exists(ancestor)) {
            missing.add(ancestor.getFileName());
            ancestor = ancestor.getParent();
        }
        if (ancestor == null || !Files.isDirectory(ancestor)) {
            throw new IOException("输出目录不可用：" + destination);
        }
        Path realDestination = ancestor.toRealPath();
        for (int index = missing.size() - 1; index >= 0; index--) {
            realDestination = realDestination.resolve(missing.get(index));
        }
        return realDestination;
    }

    static void export(Path root, Path destination, boolean folder) throws IOException {
        Files.createDirectories(destination.getParent());
        Path staging = Files.createTempDirectory(destination.getParent(), ".packettranslater-");
        try {
            Path artifact = staging.resolve("pack");
            if (folder) {
                Files.createDirectories(artifact);
                for (Path file : files(root)) {
                    copyMissing(file, artifact.resolve(root.relativize(file)));
                }
            } else {
                try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(artifact))) {
                    zip.setLevel(Deflater.BEST_COMPRESSION);
                    for (Path file : files(root)) {
                        zip.putNextEntry(new ZipEntry(relative(root, file)));
                        Files.copy(file, zip);
                        zip.closeEntry();
                    }
                }
            }
            Files.move(artifact, destination);
        } finally {
            removeTree(staging);
        }
    }

    static void removeTree(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
