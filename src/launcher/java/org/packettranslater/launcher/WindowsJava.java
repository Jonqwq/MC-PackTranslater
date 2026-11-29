package org.packettranslater.launcher;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class WindowsJava {
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*java\\.specification\\.version\\s*=\\s*(\\S+)");
    private static final Pattern ARCH = Pattern.compile("(?m)^\\s*os\\.arch\\s*=\\s*(\\S+)");

    private WindowsJava() {}

    static Path findBin(Path probeLog) throws IOException, InterruptedException {
        Path current = Paths.get(System.getProperty("java.home"), "bin").toAbsolutePath().normalize();
        if (compatible(System.getProperty("java.specification.version"), System.getProperty("os.arch"))
                && hasLaunchers(current)) {
            return current;
        }

        Set<Path> candidates = new LinkedHashSet<>();
        addBin(candidates, System.getenv("JAVA_HOME"), true);
        String path = System.getenv("PATH");
        if (path != null) {
            for (String entry : path.split(Pattern.quote(File.pathSeparator))) {
                addBin(candidates, entry, false);
            }
        }
        String programFiles = System.getenv("ProgramW6432");
        if (programFiles == null) {
            programFiles = System.getenv("ProgramFiles");
        }
        if (programFiles != null) {
            Path installations = Paths.get(programFiles, "Java");
            if (Files.isDirectory(installations)) {
                try (Stream<Path> folders = Files.list(installations)) {
                    folders.sorted().map(folder -> folder.resolve("bin")).forEach(candidates::add);
                } catch (IOException ignored) {
                    // The runtime can still come from JAVA_HOME or PATH.
                }
            }
        }
        candidates.remove(current);
        for (Path candidate : candidates) {
            if (hasLaunchers(candidate) && probe(candidate, probeLog)) {
                return candidate;
            }
        }
        throw new IOException("未找到 64 位 Java 17 或更新版本。请安装新版 64 位 Java，"
                + "或将 JAVA_HOME 指向现有的新版 Java 安装目录。");
    }

    private static void addBin(Set<Path> candidates, String value, boolean javaHome) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        String unquoted = value.trim().replaceFirst("^\"(.*)\"$", "$1");
        try {
            Path path = Paths.get(unquoted);
            if (path.isAbsolute()) {
                candidates.add((javaHome ? path.resolve("bin") : path).normalize());
            }
        } catch (InvalidPathException ignored) {
            // Skip invalid or non-filesystem entries in the environment.
        }
    }

    private static boolean hasLaunchers(Path bin) {
        return Files.isRegularFile(bin.resolve("java.exe")) && Files.isRegularFile(bin.resolve("javaw.exe"));
    }

    static void usePrivateTemp(ProcessBuilder builder, Path directory) {
        builder.environment().put("TEMP", directory.toString());
        builder.environment().put("TMP", directory.toString());
    }

    private static boolean probe(Path bin, Path log) throws InterruptedException {
        try {
            ProcessBuilder builder = new ProcessBuilder(bin.resolve("javaw.exe").toString(), "-XshowSettings:properties", "-version");
            usePrivateTemp(builder, log.getParent());
            Process probe = builder.redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try {
                if (!probe.waitFor(5, TimeUnit.SECONDS) || probe.exitValue() != 0) {
                    return false;
                }
            } finally {
                if (probe.isAlive()) {
                    probe.destroyForcibly();
                }
            }
            String properties = new String(Files.readAllBytes(log), StandardCharsets.ISO_8859_1);
            Matcher version = VERSION.matcher(properties);
            Matcher arch = ARCH.matcher(properties);
            return version.find() && arch.find() && compatible(version.group(1), arch.group(1));
        } catch (IOException ignored) {
            return false;
        }
    }

    private static boolean compatible(String version, String arch) {
        if (!"amd64".equalsIgnoreCase(arch) && !"x86_64".equalsIgnoreCase(arch)) {
            return false;
        }
        try {
            return Integer.parseInt(version) >= 17;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
