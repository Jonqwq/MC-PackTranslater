package org.packtranslater.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.packtranslater.core.PackFiles.files;
import static org.packtranslater.core.PackFiles.relative;
import static org.packtranslater.core.PackJson.*;
import static org.packtranslater.core.ResourceRules.modelNode;
import static org.packtranslater.core.ResourceRules.wrap;

final class SpecialItems {
    private static final List<String> COLORS = array(TextureNames.TABLES.get("colors")).asList().stream()
            .map(PackJson::string).toList();

    private SpecialItems() {}

    static boolean isSpecial(String name) {
        return name.equals("bed") || COLORS.stream().anyMatch(color -> name.equals(color + "_bed"))
                || HeadTextures.HEADS.stream().anyMatch(head -> head.legacyModel().equals(name) || head.modernModel().equals(name));
    }

    static void migrate(Path root, Versions.Profile target, ConversionReport report) throws IOException {
        Path minecraft = root.resolve("assets/minecraft");
        Path textures = minecraft.resolve("textures");
        HeadTextures.migrate(root, textures, target, report);
        int count = 0;
        for (String color : COLORS) {
            String name = color + "_bed";
            if (target.major() < 4 && !color.equals("red")) {
                continue;
            }
            Path legacyIcon = Files.isRegularFile(textures.resolve("items/bed.png"))
                    ? textures.resolve("items/bed.png") : textures.resolve("item/red_bed.png");
            Path icon = target.major() >= 4 ? textures.resolve("item/" + name + ".png") : legacyIcon;
            if (!Files.isRegularFile(icon) && color.equals("red")) {
                icon = legacyIcon;
            }
            count += migrateItem(root, minecraft, color.equals("red") ? "bed" : "", name,
                    icon, target, color, null, report);
        }
        for (HeadTextures.Head head : HeadTextures.HEADS) {
            if (target.major() < 4 && head.legacyModel().isEmpty() || target.flatSkullIcons()) {
                continue;
            }
            Path icon = textures.resolve((target.major() >= 4 ? "item/" : "items/") + head.icon() + ".png");
            count += migrateItem(root, minecraft, head.legacyModel(), head.modernModel(), icon,
                    target, null, head.kind(), report);
        }
        Path skull = minecraft.resolve("models/item/skull.json");
        Path template = minecraft.resolve("models/item/template_skull.json");
        count += migrateTemplate(minecraft, target, skull, template, report);
        if (target.major() >= 46) {
            count += rewriteSpecialDefinitions(root, target, report);
        }
        if (count > 0) {
            report.changed("适配了 " + count + " 份床和头颅的物品模型或定义。");
        }
    }

    private static int migrateTemplate(Path minecraft, Versions.Profile target, Path skull, Path template,
                                       ConversionReport report) throws IOException {
        Path from = target.major() >= 4 ? skull : template;
        Path to = target.major() >= 4 ? template : skull;
        boolean modern = target.major() >= 46;
        JsonObject value = read(Files.isRegularFile(to) ? to : from, report);
        if (value == null) {
            return 0;
        }
        if (modern && builtinEntity(string(value.get("parent")))) {
            value.remove("parent");
        } else if (!modern && !value.has("parent") && !value.has("elements")) {
            value.addProperty("parent", "builtin/entity");
        }
        return writeIfChanged(minecraft.getParent().getParent(), to, value, report);
    }

    private static int migrateItem(Path root, Path minecraft, String legacy, String modern, Path icon,
                                   Versions.Profile target, String bed, String head, ConversionReport report) throws IOException {
        boolean flattened = target.major() >= 4;
        String name = flattened ? modern : legacy;
        if (name.isEmpty()) {
            return 0;
        }
        Path output = minecraft.resolve("models/item/" + name + ".json");
        Path definition = minecraft.resolve("items/" + modern + ".json");
        Path fallback = minecraft.resolve("models/item/" + (flattened ? legacy : modern) + ".json");
        JsonObject model = read(Files.isRegularFile(output) ? output : fallback, report);
        JsonObject existingDefinition = read(definition, report);
        JsonObject loadedModel = null;
        if (target.major() < 46 && existingDefinition != null && !Files.isRegularFile(output)) {
            JsonObject node = object(existingDefinition.get("model"));
            if (type(node).equals("model")) {
                Path source = ResourceRules.modelPath(root, string(node.get("model")), "minecraft");
                loadedModel = source == null ? null : read(source, report);
            } else {
                String base = string(node.get("base"));
                Path basePath = ResourceRules.modelPath(root, base, "minecraft");
                loadedModel = basePath == null ? null : read(basePath, report);
                if (loadedModel != null) {
                    loadedModel = loadedModel.deepCopy();
                    loadedModel.addProperty("parent", bed != null ? flattened ? "minecraft:item/template_bed" : "builtin/entity"
                            : flattened ? "minecraft:item/template_skull" : "minecraft:item/skull");
                }
                String texture = string(object(node.get("model")).get("texture"));
                if (head != null && !texture.isEmpty()) {
                    Path fixed = HeadTextures.fixedTexture(root, node);
                    JsonObject fixedModel = fixed != null && !head.equals("dragon") && !head.equals("piglin")
                            ? HeadTextures.fixedModel(root, fixed, loadedModel == null ? model : loadedModel, target.major()) : null;
                    if (fixedModel != null) {
                        loadedModel = fixedModel;
                        report.changed("为旧版头颅物品生成固定贴图模型：" + modern);
                    } else {
                        report.warn("目标版本使用原有实体贴图，单独指定的头颅贴图仍留在新版物品定义中：" + modern);
                    }
                }
            }
        }
        if (loadedModel != null) {
            model = loadedModel;
        }
        boolean hasIcon = Files.isRegularFile(icon) && !icon.getFileName().toString().equals(".png");
        if (model == null && !hasIcon) {
            return 0;
        }
        if (Files.isRegularFile(output) && read(output, report) == null) {
            return 0;
        }

        boolean fromBuiltin = model != null && entityModel(model, bed != null);
        if (model == null || hasIcon && fromBuiltin && existingDefinition == null && bed != null
                && icon.getFileName().toString().equals("bed.png")) {
            JsonObject generated = new JsonObject();
            if (model != null && model.has("display")) {
                generated.add("display", model.get("display").deepCopy());
            }
            generated.addProperty("parent", target.major() == 1 ? "builtin/generated" : "minecraft:item/generated");
            JsonObject references = new JsonObject();
            String texture = relative(minecraft.resolve("textures"), icon);
            references.addProperty("layer0", "minecraft:" + texture.substring(0, texture.length() - 4));
            generated.add("textures", references);
            model = generated;
            fromBuiltin = false;
        }
        if (fromBuiltin) {
            if (bed != null) {
                model.addProperty("parent", flattened ? "minecraft:item/template_bed" : "builtin/entity");
                if (target.major() >= 46) {
                    JsonObject slots = object(model.get("textures"));
                    if (!slots.has("particle")) {
                        slots.addProperty("particle", "minecraft:block/" + bed + "_wool");
                    }
                    model.add("textures", slots);
                }
            } else if (!flattened && target.major() == 1) {
                model.addProperty("parent", "builtin/entity");
            } else {
                model.addProperty("parent", flattened ? "minecraft:item/template_skull" : "minecraft:item/skull");
            }
        } else {
            String parent = bare(string(model.get("parent")));
            if (target.major() >= 2 && parent.equals("builtin/generated")) {
                model.addProperty("parent", "minecraft:item/generated");
            } else if (target.major() == 1 && parent.equals("item/generated")) {
                model.addProperty("parent", "builtin/generated");
            }
        }
        if (flattened && !fromBuiltin) {
            List<JsonObject> hierarchy = hierarchy(root, model, report);
            if (bed != null) {
                BedInventoryModel.fit(hierarchy, model, report);
            }
            if (target.major() >= 12) {
                registerEntitySprites(root, hierarchy, report);
            }
        }
        int count = writeIfChanged(root, output, model, report);
        if (target.major() >= 46 && existingDefinition == null && !Files.exists(definition)) {
            String base = "minecraft:item/" + modern;
            JsonObject node = fromBuiltin ? bed != null ? bedNode(base, "minecraft:" + bed, target.major())
                    : headNode(base, head, target.major()) : modelNode(base);
            count += writeIfChanged(root, definition, wrap(node), report);
        } else if (target.major() >= 46 && fromBuiltin && existingDefinition != null) {
            JsonObject node = object(existingDefinition.get("model"));
            String base = string(node.get("base"));
            if (type(node).equals("model") && bare(string(node.get("model"))).equals("item/" + modern)) {
                String id = "minecraft:item/" + modern;
                existingDefinition.add("model", bed != null ? bedNode(id, "minecraft:" + bed, target.major())
                        : headNode(id, head, target.major()));
                count += writeIfChanged(root, definition, existingDefinition, report);
            } else if (head != null && type(node).equals("special") && base.equals("minecraft:item/template_skull")
                    && !modern.equals("dragon_head")) {
                node.addProperty("base", "minecraft:item/" + modern);
                count += writeIfChanged(root, definition, existingDefinition, report);
            }
        }
        return count;
    }

    private static boolean entityModel(JsonObject model, boolean bed) {
        String parent = bare(string(model.get("parent")));
        return !model.has("elements") && (builtinEntity(parent) || (!bed && (parent.equals("item/skull")
                || parent.equals("item/template_skull"))) || bed && parent.equals("item/template_bed"));
    }

    private static boolean builtinEntity(String parent) {
        return bare(parent).equals("builtin/entity");
    }

    private static int rewriteSpecialDefinitions(Path root, Versions.Profile target, ConversionReport report) throws IOException {
        int count = 0;
        for (Path file : files(root.resolve("assets"))) {
            if (!relative(root, file).matches("assets/[^/]+/items/.+\\.json")) {
                continue;
            }
            JsonObject definition = read(file, report);
            if (definition == null) {
                continue;
            }
            JsonObject value = definition.deepCopy();
            if (value.has("model")) {
                value.add("model", updateNode(value.get("model"), target.major(), report));
            }
            if (!value.equals(definition)) {
                count += writeIfChanged(root, file, value, report);
            }
        }
        return count;
    }

    private static JsonElement updateNode(JsonElement value, int target, ConversionReport report) {
        if (value instanceof JsonArray array) {
            for (int i = 0; i < array.size(); i++) {
                array.set(i, updateNode(array.get(i), target, report));
            }
            return array;
        }
        if (!(value instanceof JsonObject node)) {
            return value;
        }
        if (type(node).equals("composite") && target < 84 && bedPair(array(node.get("models")))) {
            JsonArray halves = node.getAsJsonArray("models");
            JsonObject first = halves.get(0).getAsJsonObject();
            JsonObject second = halves.get(1).getAsJsonObject();
            if (!string(object(first.get("model")).get("texture")).equals(string(object(second.get("model")).get("texture")))) {
                report.warn("目标版本整张床共用一张图集，床物品使用第一半指定的贴图。");
            }
            return updateNode(first, target, report);
        }
        if (!type(node).equals("special")) {
            for (var field : node.entrySet()) {
                field.setValue(updateNode(field.getValue(), target, report));
            }
            return node;
        }
        JsonObject renderer = object(node.get("model"));
        String rendererType = type(renderer);
        if (rendererType.equals("bed")) {
            if (target >= 84 && !renderer.has("part")) {
                JsonObject composite = bedNode(string(node.get("base")), string(renderer.get("texture")), target);
                if (node.has("transformation")) {
                    composite.add("transformation", node.get("transformation"));
                }
                return composite;
            }
            if (target < 84) {
                renderer.remove("part");
                node.remove("transformation");
            }
        }
        if (rendererType.equals("head") || rendererType.equals("player_head")) {
            boolean player = rendererType.equals("player_head") || bare(string(renderer.get("kind"))).equals("player");
            if (player && target >= 63 && !renderer.has("texture")) {
                renderer.addProperty("type", "minecraft:player_head");
                renderer.remove("kind");
                renderer.remove("animation");
            } else if (rendererType.equals("player_head") && target < 63) {
                renderer.addProperty("type", "minecraft:head");
                renderer.addProperty("kind", "player");
            }
            if (target >= 84 && !node.has("transformation")) {
                node.add("transformation", transform(vector(1, 0, 0, 0), vector(0.5, 0, 0.5)));
            } else if (target < 84) {
                node.remove("transformation");
            }
        }
        return node;
    }

    private static boolean bedPair(JsonArray halves) {
        if (halves.size() != 2) {
            return false;
        }
        Set<String> parts = new HashSet<>();
        for (JsonElement half : halves) {
            JsonObject node = object(half);
            JsonObject renderer = object(node.get("model"));
            if (!type(node).equals("special") || !type(renderer).equals("bed")) {
                return false;
            }
            parts.add(string(renderer.get("part")));
        }
        return parts.equals(Set.of("head", "foot"));
    }

    private static JsonObject bedNode(String base, String texture, int format) {
        JsonObject renderer = new JsonObject();
        renderer.addProperty("type", "minecraft:bed");
        renderer.addProperty("texture", texture);
        if (format < 84) {
            return specialNode(base, renderer);
        }
        JsonObject composite = new JsonObject();
        composite.addProperty("type", "minecraft:composite");
        JsonArray halves = new JsonArray();
        for (String half : List.of("head", "foot")) {
            JsonObject part = renderer.deepCopy();
            part.addProperty("part", half);
            JsonObject special = specialNode(base, part);
            special.add("transformation", transform(vector(0, -Math.sqrt(0.5), Math.sqrt(0.5), 0),
                    vector(1, 0.5625, half.equals("head") ? 1 : 0)));
            halves.add(special);
        }
        composite.add("models", halves);
        return composite;
    }

    private static JsonObject headNode(String base, String kind, int format) {
        JsonObject head = new JsonObject();
        boolean profile = kind.equals("player") && format >= 63;
        head.addProperty("type", profile ? "minecraft:player_head" : "minecraft:head");
        if (!profile) {
            head.addProperty("kind", kind);
        }
        JsonObject node = specialNode(base, head);
        if (format >= 84) {
            node.add("transformation", transform(vector(1, 0, 0, 0), vector(0.5, 0, 0.5)));
        }
        return node;
    }

    private static JsonObject specialNode(String base, JsonObject renderer) {
        JsonObject node = new JsonObject();
        node.addProperty("type", "minecraft:special");
        node.addProperty("base", base);
        node.add("model", renderer);
        return node;
    }

    private static JsonObject transform(JsonArray rotation, JsonArray translation) {
        JsonObject result = new JsonObject();
        result.add("left_rotation", rotation);
        result.add("right_rotation", vector(0, 0, 0, 1));
        result.add("scale", vector(1, 1, 1));
        result.add("translation", translation);
        return result;
    }

    private static JsonArray vector(double... coordinates) {
        JsonArray result = new JsonArray();
        for (double value : coordinates) {
            result.add(value);
        }
        return result;
    }

    private static List<JsonObject> hierarchy(Path root, JsonObject model, ConversionReport report) throws IOException {
        List<JsonObject> hierarchy = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        JsonObject next = model;
        while (next != null) {
            hierarchy.add(next);
            String parent = ResourceRules.qualify(string(next.get("parent")), "minecraft");
            if (!visited.add(parent)) {
                break;
            }
            Path path = ResourceRules.modelPath(root, parent, "minecraft");
            next = path == null ? null : read(path, report);
        }
        return hierarchy;
    }

    private static void registerEntitySprites(Path root, List<JsonObject> models, ConversionReport report) throws IOException {
        Set<String> textures = new java.util.TreeSet<>();
        for (JsonObject model : models) {
            for (JsonElement slot : object(model.get("textures")).asMap().values()) {
                String id = string(slot);
                if (!ResourceRules.validId(id)) {
                    continue;
                }
                id = ResourceRules.qualify(id, "minecraft");
                String[] parts = id.split(":", 2);
                if (parts[1].startsWith("entity/")
                        && Files.isRegularFile(root.resolve("assets/" + parts[0] + "/textures/" + parts[1] + ".png"))) {
                    textures.add(id);
                }
            }
        }
        if (textures.isEmpty()) {
            return;
        }
        Path path = root.resolve("assets/minecraft/atlases/blocks.json");
        JsonObject atlas = read(path, report);
        if (atlas == null && Files.exists(path)) {
            return;
        }
        if (atlas == null) {
            atlas = new JsonObject();
        }
        JsonArray sources = array(atlas.get("sources"));
        for (var source : sources) {
            JsonObject rule = object(source);
            String id = string(rule.get("sprite"));
            if (id.isEmpty()) {
                id = string(rule.get("resource"));
            }
            textures.remove(ResourceRules.qualify(id, "minecraft"));
        }
        if (textures.isEmpty()) {
            return;
        }
        for (String texture : textures) {
            JsonObject sprite = new JsonObject();
            sprite.addProperty("type", "minecraft:single");
            sprite.addProperty("resource", texture);
            sources.add(sprite);
        }
        atlas.add("sources", sources);
        writeIfChanged(root, path, atlas, report);
        report.changed("为床或头颅的自定义几何补齐实体贴图图集引用。");
    }

    private static String type(JsonObject node) {
        return bare(string(node.get("type")));
    }

    private static String bare(String name) {
        return name.replaceFirst("^minecraft:", "");
    }
}
