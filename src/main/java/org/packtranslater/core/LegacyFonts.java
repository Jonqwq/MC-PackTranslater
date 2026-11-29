package org.packtranslater.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.packtranslater.core.PackFiles.files;
import static org.packtranslater.core.PackImages.image;
import static org.packtranslater.core.PackJson.*;

final class LegacyFonts {
    private LegacyFonts() {}

    static void migrate(Path root, int source, int target, ConversionReport report) throws IOException {
        if (source >= 15 || target < 15) {
            return;
        }
        Path minecraft = root.resolve("assets/minecraft");
        Path images = minecraft.resolve("textures/font");
        Path fonts = minecraft.resolve("font");
        JsonArray pages = new JsonArray();
        for (Path path : files(images)) {
            String file = path.getFileName().toString();
            if (!path.getParent().equals(images) || !file.matches("unicode_page_[0-9a-f]{2}\\.png")) {
                continue;
            }
            int start = Integer.parseInt(file.substring(13, 15), 16) * 256;
            var texture = image(path);
            if (texture.getWidth() % 16 != 0 || texture.getHeight() % 16 != 0) {
                report.warn("保留尺寸不符的 Unicode 字体页：" + file);
                continue;
            }
            JsonArray rows = new JsonArray();
            for (int row = 0; row < 16; row++) {
                StringBuilder characters = new StringBuilder(16);
                for (int column = 0; column < 16; column++) {
                    char glyph = (char) (start + row * 16 + column);
                    characters.append(Character.isSurrogate(glyph) || Character.isISOControl(glyph) ? '\0' : glyph);
                }
                rows.add(characters.toString());
            }
            JsonObject bitmap = new JsonObject();
            bitmap.addProperty("type", "minecraft:bitmap");
            bitmap.addProperty("file", "minecraft:font/" + file);
            bitmap.addProperty("height", 8);
            bitmap.addProperty("ascent", 7);
            bitmap.add("chars", rows);
            pages.add(bitmap);
        }
        JsonObject fallback = new JsonObject();
        fallback.addProperty("type", "minecraft:reference");
        fallback.addProperty("id", "minecraft:include/unifont");
        int count = 0;
        for (Path path : files(fonts)) {
            if (!path.getFileName().toString().endsWith(".json")) {
                continue;
            }
            JsonObject font = read(path, report);
            if (font == null) {
                continue;
            }
            JsonArray providers = new JsonArray();
            for (var provider : array(font.get("providers"))) {
                String type = string(object(provider).get("type"));
                if (type.equals("legacy_unicode") || type.equals("minecraft:legacy_unicode")) {
                    providers.addAll(pages);
                    providers.add(fallback);
                } else {
                    providers.add(provider);
                }
            }
            if (font.has("providers") && !providers.equals(font.get("providers"))) {
                font.add("providers", providers);
                count += writeIfChanged(root, path, font, report);
            }
        }
        Path uniform = fonts.resolve("uniform.json");
        if (!pages.isEmpty() && !Files.exists(uniform)) {
            pages.add(fallback);
            JsonObject font = new JsonObject();
            font.add("providers", pages);
            write(uniform, font);
            count++;
        }
        if (count > 0) {
            report.changed("适配了 " + count + " 份 Unicode 字体定义。");
        }
    }
}
