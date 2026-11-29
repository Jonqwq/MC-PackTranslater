package org.packettranslater.core;

import com.google.gson.JsonObject;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.packettranslater.core.PackFiles.*;
import static org.packettranslater.core.PackImages.*;
import static org.packettranslater.core.PackJson.*;

final class AtlasRules {
    private AtlasRules() {}

    static void migrate(Path root, int source, int target, Integer glint, ConversionReport report) throws IOException {
        Path textures = root.resolve("assets/minecraft/textures");
        if ((source < 5) != (target < 5)) {
            chests(root, textures.resolve("entity/chest"), target < 5, report);
        }
        if ((source < 18) != (target < 18)) {
            gui(root, textures, target < 18, report);
        }
        equipment(textures, source, target, report);
        glint(root, textures.resolve("misc"), source, target, glint, report);
    }

    private static void chests(Path root, Path directory, boolean reverse, ConversionReport report) throws IOException {
        JsonObject recipes = data("chest-regions").getAsJsonObject();
        for (String name : List.of("normal", "trapped", "christmas", "ender")) {
            Path single = directory.resolve(name + ".png");
            if (Files.isRegularFile(single)) {
                BufferedImage input = image(single);
                if (input.getHeight() % 64 == 0 && input.getWidth() == input.getHeight()) {
                    BufferedImage output = blank(input.getWidth(), input.getHeight());
                    chestRegions(recipes, "single", input, output, reverse);
                    backup(root, single);
                    png(single, output);
                    report.changed("重排单箱纹理：" + name);
                } else {
                    report.warn("保留尺寸不符的箱子纹理：" + single.getFileName());
                }
            }
            Path both = directory.resolve(name + "_double.png");
            if (!reverse && Files.isRegularFile(both)) {
                BufferedImage input = image(both);
                if (input.getHeight() % 64 != 0 || input.getWidth() != 2 * input.getHeight()) {
                    report.warn("保留尺寸不符的双箱纹理：" + both.getFileName());
                    continue;
                }
                for (String side : List.of("left", "right")) {
                    Path path = directory.resolve(name + "_" + side + ".png");
                    if (!Files.exists(path)) {
                        BufferedImage sideImage = blank(input.getHeight(), input.getHeight());
                        chestRegions(recipes, side, input, sideImage, false);
                        png(path, sideImage);
                        copyTextureMeta(both, path);
                        report.changed("拆分双箱纹理：" + path.getFileName());
                    }
                }
            } else if (reverse && !Files.exists(both)) {
                Path left = directory.resolve(name + "_left.png");
                Path right = directory.resolve(name + "_right.png");
                if (!Files.isRegularFile(left) || !Files.isRegularFile(right)) {
                    continue;
                }
                BufferedImage l = image(left);
                BufferedImage r = image(right);
                if (l.getWidth() != l.getHeight() || l.getWidth() != r.getWidth()
                        || l.getHeight() != r.getHeight() || l.getHeight() % 64 != 0) {
                    report.warn("双箱左右贴图尺寸不一致：" + name);
                    continue;
                }
                BufferedImage combined = blank(l.getWidth() * 2, l.getHeight());
                chestRegions(recipes, "left", l, combined, true);
                chestRegions(recipes, "right", r, combined, true);
                png(both, combined);
                copyTextureMeta(left, both);
                report.changed("合并双箱纹理：" + name);
            }
        }
    }

    private static void chestRegions(JsonObject recipes, String side, BufferedImage source, BufferedImage output, boolean reverse) {
        int scale = source.getHeight() / 64;
        for (var row : array(recipes.get(side))) {
            var region = row.getAsJsonArray();
            int sx = region.get(0).getAsInt() * scale;
            int sy = region.get(1).getAsInt() * scale;
            int dx = region.get(2).getAsInt() * scale;
            int dy = region.get(3).getAsInt() * scale;
            int width = region.get(4).getAsInt() * scale;
            int height = region.get(5).getAsInt() * scale;
            boolean flipX = region.get(7).getAsInt() == 1;
            boolean flipY = region.get(8).getAsInt() == 1;
            if (reverse) {
                blit(source, dx, dy, width, height, output, sx, sy, flipX, flipY);
            } else {
                blit(source, sx, sy, width, height, output, dx, dy, flipX, flipY);
            }
        }
    }

    private static void gui(Path root, Path textures, boolean reverse, ConversionReport report) throws IOException {
        Map<Path, BufferedImage> atlases = new HashMap<>();
        int count = 0;
        for (var entry : data("gui-sprites").getAsJsonArray()) {
            JsonObject sprite = entry.getAsJsonObject();
            Path atlas = textures.resolve(string(sprite.get("source")));
            Path image = textures.resolve(string(sprite.get("target")));
            int baseWidth = sprite.get("source_width").getAsInt();
            int baseHeight = sprite.get("source_height").getAsInt();
            int width = sprite.get("width").getAsInt();
            int height = sprite.get("height").getAsInt();
            int x = sprite.get("x").getAsInt();
            int y = sprite.get("y").getAsInt();
            if (reverse && Files.isRegularFile(image)) {
                BufferedImage tile = image(image);
                BufferedImage packed = atlases.get(atlas);
                if (packed == null) {
                    int scale = Math.max(1, tile.getWidth() / width);
                    packed = Files.isRegularFile(atlas) ? image(atlas) : blank(baseWidth * scale, baseHeight * scale);
                }
                int scale = packed.getWidth() / baseWidth;
                if (scale > 0 && packed.getHeight() == baseHeight * scale && packed.getWidth() == baseWidth * scale) {
                    BufferedImage resized = resize(tile, 0, 0, tile.getWidth(), tile.getHeight(), width * scale, height * scale);
                    blit(resized, 0, 0, width * scale, height * scale, packed, x * scale, y * scale, false, false);
                    atlases.put(atlas, packed);
                    count++;
                }
            } else if (!reverse && Files.isRegularFile(atlas) && !Files.exists(image)) {
                BufferedImage packed = atlases.get(atlas);
                if (packed == null) {
                    packed = image(atlas);
                    atlases.put(atlas, packed);
                }
                int scale = packed.getWidth() / baseWidth;
                if (scale > 0 && packed.getWidth() == scale * baseWidth && packed.getHeight() == scale * baseHeight
                        && x + width <= baseWidth && y + height <= baseHeight) {
                    png(image, packed.getSubimage(x * scale, y * scale, width * scale, height * scale));
                    count++;
                }
            }
        }
        if (reverse) {
            for (var entry : atlases.entrySet()) {
                backup(root, entry.getKey());
                png(entry.getKey(), entry.getValue());
            }
        }
        if (count > 0) {
            report.changed((reverse ? "合并" : "拆分") + "了 " + count + " 张 GUI 精灵。");
        }
    }

    private static void equipment(Path textures, int source, int target, ConversionReport report) throws IOException {
        int count = 0;
        for (String material : List.of("leather", "chainmail", "iron", "gold", "diamond", "netherite", "turtle")) {
            for (int layer = 1; layer <= 2; layer++) {
                String folder = layer == 1 ? "humanoid" : "humanoid_leggings";
                count += alias(textures, source, target, 42, "models/armor/" + material + "_layer_" + layer,
                        "entity/equipment/" + folder + "/" + material);
                if (material.equals("leather")) {
                    count += alias(textures, source, target, 42, "models/armor/leather_layer_" + layer + "_overlay",
                            "entity/equipment/" + folder + "/leather_overlay");
                }
            }
        }
        count += alias(textures, source, target, 42, "entity/elytra", "entity/equipment/wings/elytra");
        count += alias(textures, source, target, 55, "entity/pig/pig", "entity/pig/temperate_pig");
        count += alias(textures, source, target, 55, "entity/cow/cow", "entity/cow/temperate_cow");
        count += alias(textures, source, target, 55, "entity/chicken", "entity/chicken/temperate_chicken");
        count += alias(textures, source, target, 55, "entity/sheep/sheep_fur", "entity/sheep/sheep_wool");
        if (count > 0) {
            report.changed("迁移了 " + count + " 个装备和实体纹理路径。");
        }
    }

    private static int alias(Path textures, int source, int target, int threshold, String old, String modern) throws IOException {
        if ((source < threshold) == (target < threshold)) {
            return 0;
        }
        Path from = textures.resolve((target < threshold ? modern : old) + ".png");
        Path to = textures.resolve((target < threshold ? old : modern) + ".png");
        if (copyMissing(from, to)) {
            copyTextureMeta(from, to);
            return 1;
        }
        return 0;
    }

    private static void glint(Path root, Path misc, int source, int target, Integer color, ConversionReport report) throws IOException {
        String legacy = "enchanted_item_glint";
        List<String> modern = List.of("enchanted_glint_item", "enchanted_glint_entity", "enchanted_glint_armor");
        int count = 0;
        Path old = misc.resolve(legacy + ".png");
        for (String name : target < 13 ? List.of(legacy) : modern) {
            Path targetPath = misc.resolve(name + ".png");
            boolean exists = Files.isRegularFile(targetPath);
            Path input = exists ? targetPath : target < 13 ? misc.resolve(modern.get(0) + ".png") : old;
            if (!Files.isRegularFile(input)) {
                continue;
            }
            if (color == null && (source < 5) == (target < 5)) {
                if (copyMissing(input, targetPath)) {
                    copyTextureMeta(input, targetPath);
                    count++;
                }
                continue;
            }
            BufferedImage pattern = image(input);
            int[] tint = {128, 64, 204};
            double[] channels = new double[3];
            double peak = 1;
            for (int i = 0; i < 3; i++) {
                channels[i] = color == null ? (target < 5 ? 255.0 / tint[i] : tint[i] / 255.0)
                        : ((color >> (16 - i * 8)) & 255) / (target < 5 ? (double) tint[i] : 255.0);
                peak = Math.max(peak, channels[i]);
            }
            BufferedImage output = blank(pattern.getWidth(), pattern.getHeight());
            for (int y = 0; y < pattern.getHeight(); y++) {
                for (int x = 0; x < pattern.getWidth(); x++) {
                    int pixel = pattern.getRGB(x, y);
                    int out = pixel & 0xff000000;
                    int brightness = Math.max((pixel >> 16) & 255, Math.max((pixel >> 8) & 255, pixel & 255));
                    for (int i = 0; i < 3; i++) {
                        int shift = 16 - i * 8;
                        int channel = color == null ? (pixel >> shift) & 255 : brightness;
                        out |= (int) Math.round(channel * channels[i] / peak) << shift;
                    }
                    output.setRGB(x, y, out);
                }
            }
            backup(root, targetPath);
            png(targetPath, output);
            copyTextureMeta(input, targetPath);
            count++;
        }
        if (count > 0) {
            report.changed("适配了 " + count + " 张附魔光效贴图。");
        } else if (color != null) {
            report.warn("此包没有可着色的附魔贴图。");
        }
    }
}
