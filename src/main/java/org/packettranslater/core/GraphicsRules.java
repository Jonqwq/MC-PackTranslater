package org.packettranslater.core;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.regex.Pattern;

import static org.packettranslater.core.PackFiles.*;
import static org.packettranslater.core.PackJson.*;

final class GraphicsRules {
    private static final Pattern SHADER = Pattern.compile("assets/[^/]+/(?:shaders|post_effect)/.+\\.(?:vsh|fsh|gsh|csh|glsl|json|properties)");
    private static final Pattern IMPORT = Pattern.compile("(?m)(#moj_import\\s*<)([^>:\\s]+)(>)");

    private GraphicsRules() {}

    static void migrate(Path root, int source, Versions.Profile target, ConversionReport report) throws IOException {
        Path cache = root.resolve("fastpack/original-shaders");
        Path profile = cache.resolve("profile.json");
        Path variant = root.resolve("fastpack/variants").resolve(target.id());
        List<Path> shaders = files(root.resolve("assets")).stream().filter(path -> SHADER.matcher(relative(root, path)).matches()).toList();
        List<Path> override = files(variant.resolve("assets"));
        boolean restore = !override.isEmpty() || Files.isRegularFile(profile)
                && number(json(profile).get("source_format"), -1) == target.major();
        if (!override.isEmpty() || !restore && generation(source) != generation(target.major()) && !shaders.isEmpty()) {
            for (Path file : shaders) {
                copyMissing(file, cache.resolve(root.relativize(file)));
                Files.delete(file);
            }
            if (!Files.exists(profile)) {
                JsonObject value = new JsonObject();
                value.addProperty("source_format", source);
                write(profile, value);
            }
            if (override.isEmpty()) {
                report.warn("已备份并停用 " + shaders.size() + " 个跨渲染代际的着色器文件。");
            }
        }
        if (restore) {
            Path base = override.isEmpty() ? cache : variant;
            List<Path> entries = override.isEmpty() ? files(cache.resolve("assets")) : override;
            for (Path path : entries) {
                Path output = root.resolve(base.relativize(path));
                Files.createDirectories(output.getParent());
                Files.copy(path, output, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!entries.isEmpty()) {
                report.changed("应用了 " + target.id() + " 的着色器资源变体。");
            }
        }
        int imports = 0;
        if (target.major() >= 55) {
            for (Path path : files(root.resolve("assets"))) {
                String name = relative(root, path);
                if (!SHADER.matcher(name).matches() || !name.matches(".*\\.(vsh|fsh|glsl)$")) {
                    continue;
                }
                String content = Files.readString(path);
                String updated = IMPORT.matcher(content).replaceAll("$1minecraft:$2$3");
                if (!updated.equals(content)) {
                    copyMissing(path, cache.resolve(root.relativize(path)));
                    Files.writeString(path, updated);
                    imports++;
                }
            }
        }
        if (imports > 0) {
            report.changed("更新了 " + imports + " 份着色器的导入命名空间。");
        }
        sky(root, target.major(), report);
    }

    private static int generation(int format) {
        if (format <= 6) return 0;
        if (format <= 54) return 1;
        if (format <= 62) return 2;
        if (format <= 87) return 3;
        return format <= 96 ? 4 : 5;
    }

    private static void sky(Path root, int format, ConversionReport report) throws IOException {
        Path minecraft = root.resolve("assets/minecraft");
        String from = format == 1 ? "optifine" : "mcpatcher";
        String to = format == 1 ? "mcpatcher" : "optifine";
        Path oldSky = minecraft.resolve(from + "/sky");
        Path sky = minecraft.resolve(to + "/sky");
        int count = 0;
        for (Path path : files(oldSky)) {
            Path output = sky.resolve(oldSky.relativize(path));
            if (copyMissing(path, output)) {
                count++;
                if (path.getFileName().toString().endsWith(".properties")) {
                    String text = Files.readString(output, java.nio.charset.StandardCharsets.ISO_8859_1);
                    String updated = text.replaceAll("(?m)(^\\s*source\\s*[:=]\\s*/?)" + from + "/sky/", "$1" + to + "/sky/");
                    if (!updated.equals(text)) {
                        Files.writeString(output, updated, java.nio.charset.StandardCharsets.ISO_8859_1);
                    }
                }
            }
        }
        if (count > 0) {
            report.changed("迁移了 " + count + " 个 " + to + " 天空文件。");
        }
    }
}
