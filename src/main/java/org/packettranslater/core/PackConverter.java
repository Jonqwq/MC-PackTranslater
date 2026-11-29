package org.packettranslater.core;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import static org.packettranslater.core.PackFiles.*;
import static org.packettranslater.core.PackJson.*;

public final class PackConverter {
    public record Options(Versions.Profile source, Versions.Profile target, boolean folder, boolean lowercase,
                   boolean languages, String description, Integer glintColor) {}
    public record Probe(String root, int packFormat, int fileCount, String description) {
        public String toJson() {
            return PackJson.pretty(this);
        }
    }

    private PackConverter() {}

    public static ConversionReport convert(Path input, Path output, Options options, Consumer<String> progress) throws IOException {
        Path source = input.toRealPath();
        Path destination = validateOutput(source, output);
        Path work = Files.createTempDirectory("packettranslater-");
        try {
            progress.accept("读取源包");
            Path root = unpack(source, work.resolve("input"));
            JsonObject meta;
            try {
                meta = json(root.resolve("pack.mcmeta"));
            } catch (IOException e) {
                meta = new JsonObject();
            }
            JsonObject pack = object(meta.get("pack"));
            int detected = Versions.major(pack);
            int sourceFormat = options.source == null ? Math.max(1, detected) : options.source.major();
            ConversionReport report = new ConversionReport(sourceFormat, options.target, destination, files(root).size());
            if (detected == 0 && options.source == null) {
                report.warn("源包缺少可识别的格式号，按格式 1 转换。可用 --from 指定源版本。");
            }
            if (options.lowercase && options.target.major() >= 3) {
                normalize(root, report);
            }
            progress.accept("适配纹理、模型和语言");
            GraphicsRules.migrate(root, sourceFormat, options.target, report);
            ResourceRules.migrate(root, sourceFormat, options.target, options.languages, report);
            progress.accept("重建床和头颅材质");
            BedTextures.migrate(root, options.target, report);
            SpecialItems.migrate(root, options.target, report);
            ItemDefinitions.migrate(root, sourceFormat, options.target, report);
            progress.accept("适配实体、界面和附魔纹理");
            AtlasRules.migrate(root, sourceFormat, options.target.major(), options.glintColor, report);
            LegacyFonts.migrate(root, sourceFormat, options.target.major(), report);
            writeMetadata(root.resolve("pack.mcmeta"), meta, options);
            progress.accept("导出资源包");
            export(root, destination, options.folder);
            return report;
        } finally {
            removeTree(work);
        }
    }

    public static Probe probe(Path source) throws IOException {
        Path work = Files.createTempDirectory("packettranslater-probe-");
        try {
            Path unpacked = work.resolve("input");
            Path root = unpack(source.toRealPath(), unpacked);
            JsonObject pack = object(json(root.resolve("pack.mcmeta")).get("pack"));
            var description = pack.get("description");
            return new Probe(root.equals(unpacked) ? "." : relative(unpacked, root), Versions.major(pack),
                    files(root).size(), description != null && !description.isJsonPrimitive() ? description.toString() : string(description));
        } finally {
            removeTree(work);
        }
    }

    public static Path validateOutput(Path source, Path output) throws IOException {
        return PackFiles.validateOutput(source.toRealPath(), output);
    }

    public static Path suggestOutput(Path source, String version, boolean folder) {
        return suggestOutput(source, version, folder, null, Set.of());
    }

    static Path suggestOutput(Path source, String version, boolean folder, Path directory, Set<Path> reserved) {
        Path absolute = source.toAbsolutePath().normalize();
        String name = absolute.getFileName() == null ? "pack" : absolute.getFileName().toString();
        if (!Files.isDirectory(absolute)) {
            name = name.replaceFirst("(?i)\\.zip$", "");
        }
        String base = "[" + version + "]" + name;
        String extension = folder ? "" : ".zip";
        Path parent = directory == null ? absolute.getParent() : directory;
        if (parent == null) {
            parent = absolute;
        }
        Path output = parent.resolve(base + extension);
        for (int suffix = 2; reserved.contains(output) || Files.exists(output, LinkOption.NOFOLLOW_LINKS); suffix++) {
            output = parent.resolve(base + " (" + suffix + ")" + extension);
        }
        return output;
    }

    private static void normalize(Path root, ConversionReport report) throws IOException {
        Path assets = root.resolve("assets");
        if (!Files.isDirectory(assets)) {
            return;
        }
        int count = 0;
        try (var walk = Files.walk(assets)) {
            for (Path path : walk.filter(entry -> !entry.equals(assets)).sorted(Comparator.reverseOrder()).toList()) {
                String name = path.getFileName().toString();
                String lowercase = name.toLowerCase(Locale.ROOT);
                if (name.equals(lowercase)) {
                    continue;
                }
                Path destination = path.resolveSibling(lowercase);
                if (Files.exists(destination)) {
                    if (!Files.isSameFile(path, destination)) {
                        report.warn("小写路径冲突，已保留：" + relative(root, path));
                        continue;
                    }
                    Path temp = Files.createTempDirectory(path.getParent(), ".case-");
                    Path moved = temp.resolve(name);
                    Files.move(path, moved);
                    Files.move(moved, destination);
                    Files.delete(temp);
                } else {
                    Files.move(path, destination);
                }
                count++;
            }
        }
        if (count > 0) {
            report.changed("规范化了 " + count + " 个资源路径。");
        }
    }

    private static void writeMetadata(Path path, JsonObject meta, Options options) throws IOException {
        JsonObject pack = object(meta.get("pack"));
        meta.add("pack", pack);
        if (options.description != null) {
            pack.addProperty("description", options.description);
        } else if (!pack.has("description") || pack.get("description").isJsonNull()) {
            pack.addProperty("description", "Converted for Minecraft " + options.target.id());
        }
        int format = options.target.major();
        pack.addProperty("pack_format", format);
        pack.remove("supported_formats");
        if (format >= 69) {
            pack.add("min_format", options.target.format());
            pack.add("max_format", options.target.format());
        } else {
            pack.remove("min_format");
            pack.remove("max_format");
        }
        JsonObject overlays = object(meta.get("overlays"));
        for (var value : array(overlays.get("entries"))) {
            JsonObject overlay = object(value);
            if (format >= 69 && overlay.has("formats")) {
                var range = overlay.remove("formats");
                int major = number(range, format);
                var interval = array(range);
                JsonObject objectRange = object(range);
                int min = interval.size() == 2 ? interval.get(0).getAsInt() : number(objectRange.get("min_inclusive"), major);
                int max = interval.size() == 2 ? interval.get(1).getAsInt() : number(objectRange.get("max_inclusive"), major);
                if (min < 65) {
                    overlay.add("formats", range);
                }
                if (!overlay.has("min_format")) {
                    overlay.addProperty("min_format", min);
                }
                if (!overlay.has("max_format")) {
                    overlay.addProperty("max_format", max);
                }
            } else if (format < 69 && !overlay.has("formats") && overlay.has("min_format") && overlay.has("max_format")) {
                JsonObject range = new JsonObject();
                JsonObject fields = new JsonObject();
                fields.add("min_format", overlay.get("min_format"));
                fields.add("max_format", overlay.get("max_format"));
                range.addProperty("min_inclusive", formatBound(fields, "min_format", format));
                range.addProperty("max_inclusive", formatBound(fields, "max_format", format));
                overlay.add("formats", range);
            }
        }
        write(path, meta);
    }

    private static int formatBound(JsonObject fields, String key, int fallback) {
        var format = fields.get(key);
        var parts = array(format);
        return number(parts.isEmpty() ? format : parts.get(0), fallback);
    }
}
