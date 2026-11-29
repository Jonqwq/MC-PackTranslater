package org.packettranslater.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.awt.AlphaComposite;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.packettranslater.core.PackFiles.*;
import static org.packettranslater.core.PackImages.*;
import static org.packettranslater.core.PackJson.*;

final class HeadTextures {
    record Head(String legacyModel, String modernModel, String kind, String icon, String entity) {}
    static final List<Head> HEADS = List.of(
            new Head("skull_skeleton", "skeleton_skull", "skeleton", "skull_skeleton", "skeleton/skeleton"),
            new Head("skull_wither", "wither_skeleton_skull", "wither_skeleton", "skull_wither", "skeleton/wither_skeleton"),
            new Head("skull_zombie", "zombie_head", "zombie", "skull_zombie", "zombie/zombie"),
            new Head("skull_char", "player_head", "player", "skull_steve", "steve"),
            new Head("skull_creeper", "creeper_head", "creeper", "skull_creeper", "creeper/creeper"),
            new Head("skull_dragon", "dragon_head", "dragon", "", "enderdragon/dragon"),
            new Head("", "piglin_head", "piglin", "", "piglin/piglin"));
    private static final int[][] MIRROR = {
            {4, 16, 20, 48, 4, 4}, {8, 16, 24, 48, 4, 4}, {0, 20, 24, 52, 4, 12},
            {4, 20, 20, 52, 4, 12}, {8, 20, 16, 52, 4, 12}, {12, 20, 28, 52, 4, 12},
            {44, 16, 36, 48, 4, 4}, {48, 16, 40, 48, 4, 4}, {40, 20, 40, 52, 4, 12},
            {44, 20, 36, 52, 4, 12}, {48, 20, 32, 52, 4, 12}, {52, 20, 44, 52, 4, 12}
    };

    private HeadTextures() {}

    static void migrate(Path root, Path textures, Versions.Profile target, ConversionReport report) throws IOException {
        skin(textures, target, "steve", "wide", report);
        skin(textures, target, "alex", "slim", report);
        if (!target.flatSkullIcons()) {
            return;
        }
        for (Head head : HEADS) {
            if (head.icon.isEmpty()) {
                continue;
            }
            Path output = textures.resolve("items/" + head.icon + ".png");
            if (Files.exists(output)) {
                continue;
            }
            JsonObject definition = read(root.resolve("assets/minecraft/items/" + head.modernModel + ".json"), report);
            Path fixed = fixedTexture(root, object(object(definition).get("model")));
            Path input = fixed == null ? textures.resolve("entity/" + head.entity + ".png") : fixed;
            if (!Files.isRegularFile(input)) {
                continue;
            }
            BufferedImage entity = image(input);
            int scale = entity.getWidth() / 64;
            if (scale == 0 || entity.getWidth() % 64 != 0 || entity.getHeight() < 16 * scale) {
                report.warn("无法提取头颅正面：" + head.modernModel);
                continue;
            }
            BufferedImage face = resize(entity, 8 * scale, 8 * scale, 8 * scale, 8 * scale, 16 * scale, 16 * scale);
            if (head.kind.equals("player") && !opaqueLegacyHat(entity, scale)) {
                BufferedImage hat = resize(entity, 40 * scale, 8 * scale, 8 * scale, 8 * scale, 16 * scale, 16 * scale);
                var graphics = face.createGraphics();
                try {
                    graphics.setComposite(AlphaComposite.SrcOver);
                    graphics.drawImage(hat, 0, 0, null);
                } finally {
                    graphics.dispose();
                }
            }
            png(output, face);
            report.changed("为 1.7.10 提取头颅图标：" + head.icon);
        }
    }

    static Path fixedTexture(Path root, JsonObject node) {
        JsonObject renderer = object(node.get("model"));
        if (!string(renderer.get("type")).replaceFirst("^minecraft:", "").equals("head")) {
            return null;
        }
        String id = string(renderer.get("texture"));
        if (!ResourceRules.validId(id)) {
            return null;
        }
        String[] identifier = ResourceRules.qualify(id, "minecraft").split(":", 2);
        Path path = root.resolve("assets/" + identifier[0] + "/textures/entity/" + identifier[1] + ".png");
        return Files.isRegularFile(path) ? path : null;
    }

    static JsonObject fixedModel(Path root, Path texture, JsonObject oldModel, int target) throws IOException {
        BufferedImage image = image(texture);
        int width = image.getWidth();
        int height = image.getHeight();
        if (width % 64 != 0 || width != height && width != height * 2) {
            return null;
        }
        String id = relative(root, texture).replaceFirst("^assets/", "").replace("/textures/entity/", "/");
        String file = "packettranslater/heads/" + id.substring(0, id.length() - 4);
        String folder = target < 4 ? "items" : "item";
        Path alias = root.resolve("assets/minecraft/textures/" + folder + "/" + file + ".png");
        if (copyMissing(texture, alias)) {
            copyTextureMeta(texture, alias);
        }
        JsonObject textures = new JsonObject();
        textures.addProperty("skin", "minecraft:" + folder + "/" + file);
        textures.addProperty("particle", "#skin");
        JsonObject model = new JsonObject();
        model.add("textures", textures);
        if (oldModel != null && oldModel.has("display")) {
            model.add("display", oldModel.get("display").deepCopy());
        }
        JsonArray elements = new JsonArray();
        elements.add(headCube(0, 0, width / (double) height));
        if (!opaqueLegacyHat(image, width / 64) && hasHat(image, width / 64)) {
            elements.add(headCube(32, 0.25, width / (double) height));
        }
        model.add("elements", elements);
        return model;
    }

    private static boolean hasHat(BufferedImage image, int scale) {
        for (int y = 0; y < 16 * scale; y++) {
            for (int x = 32 * scale; x < 64 * scale; x++) {
                if ((image.getRGB(x, y) >>> 24) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static JsonObject headCube(int u, double padding, double aspect) {
        JsonObject cube = new JsonObject();
        cube.add("from", vector(4 - padding, 4 - padding, 4 - padding));
        cube.add("to", vector(12 + padding, 12 + padding, 12 + padding));
        JsonObject faces = new JsonObject();
        String[] directions = {"north", "east", "south", "west", "up", "down"};
        int[][] corners = {{8, 8}, {16, 8}, {24, 8}, {0, 8}, {8, 0}, {16, 0}};
        for (int i = 0; i < directions.length; i++) {
            int x = u + corners[i][0];
            int y = corners[i][1];
            JsonObject face = new JsonObject();
            face.addProperty("texture", "#skin");
            face.add("uv", vector(x / 4.0, y * aspect / 4, (x + 8) / 4.0, (y + 8) * aspect / 4));
            faces.add(directions[i], face);
        }
        cube.add("faces", faces);
        return cube;
    }

    private static JsonArray vector(double... values) {
        JsonArray array = new JsonArray();
        for (double value : values) {
            array.add(value);
        }
        return array;
    }

    private static void skin(Path textures, Versions.Profile target, String name, String shape,
                             ConversionReport report) throws IOException {
        Path legacy = textures.resolve("entity/" + name + ".png");
        Path modern = textures.resolve("entity/player/" + shape + "/" + name + ".png");
        boolean upgrade = target.major() >= 12;
        Path input = upgrade ? legacy : modern;
        Path output = upgrade ? modern : legacy;
        if (!Files.isRegularFile(input) || Files.exists(output)) {
            return;
        }
        BufferedImage source = image(input);
        int scale = source.getWidth() / 64;
        boolean square = source.getWidth() == source.getHeight();
        boolean half = source.getWidth() == 2 * source.getHeight();
        if (scale == 0 || source.getWidth() % 64 != 0 || !square && !half) {
            report.warn("保留尺寸不符的玩家皮肤：" + relative(textures, input));
            return;
        }
        if (upgrade && half) {
            BufferedImage result = blank(source.getWidth(), source.getWidth());
            blit(source, 0, 0, source.getWidth(), source.getHeight(), result, 0, 0, false, false);
            for (int[] r : MIRROR) {
                blit(source, r[0] * scale, r[1] * scale, r[4] * scale, r[5] * scale,
                        result, r[2] * scale, r[3] * scale, true, false);
            }
            if (opaqueLegacyHat(source, scale)) {
                for (int y = 0; y < 16 * scale; y++) {
                    for (int x = 32 * scale; x < 64 * scale; x++) {
                        result.setRGB(x, y, source.getRGB(x, y) & 0xffffff);
                    }
                }
            }
            for (int[] area : new int[][]{{0, 0, 32, 16}, {0, 16, 64, 16}, {16, 48, 32, 16}}) {
                for (int y = area[1] * scale; y < (area[1] + area[3]) * scale; y++) {
                    for (int x = area[0] * scale; x < (area[0] + area[2]) * scale; x++) {
                        result.setRGB(x, y, result.getRGB(x, y) | 0xff000000);
                    }
                }
            }
            png(output, result);
        } else if (target.flatSkullIcons() && square) {
            png(output, source.getSubimage(0, 0, source.getWidth(), source.getWidth() / 2));
        } else {
            copyMissing(input, output);
            copyTextureMeta(input, output);
        }
        report.changed("迁移默认玩家皮肤路径和 UV：" + name);
    }

    private static boolean opaqueLegacyHat(BufferedImage skin, int scale) {
        if (skin.getHeight() != 32 * scale) {
            return false;
        }
        for (int y = 0; y < 32 * scale; y++) {
            for (int x = 32 * scale; x < 64 * scale; x++) {
                if ((skin.getRGB(x, y) >>> 24) < 128) {
                    return false;
                }
            }
        }
        return true;
    }
}
