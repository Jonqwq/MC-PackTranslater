package org.packtranslater.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.packtranslater.core.PackFiles.files;
import static org.packtranslater.core.PackFiles.relative;
import static org.packtranslater.core.PackJson.*;
import static org.packtranslater.core.ResourceRules.modelNode;
import static org.packtranslater.core.ResourceRules.wrap;
import static org.packtranslater.core.SpecialItems.isSpecial;

final class ItemDefinitions {
    private static final class References {
        static final JsonObject MODERN = data("modern-items").getAsJsonObject();
        static final JsonObject TRANSITIONS = data("item-transitions").getAsJsonObject();
    }

    private ItemDefinitions() {}

    static void migrate(Path root, int source, Versions.Profile target, ConversionReport report) throws IOException {
        if (source < 46 && target.major() >= 46) {
            upgrade(root, source, target.major(), report);
        } else if (source >= 46 && target.major() < 46) {
            downgrade(root, target.major(), report);
        }
    }

    private static void upgrade(Path root, int source, int target, ConversionReport report) throws IOException {
        JsonObject definitions = object(profile(References.MODERN, target).get("definitions"));
        if (target >= 69) {
            JsonObject all = object(profile(References.TRANSITIONS, target).get("definitions")).deepCopy();
            definitions.entrySet().forEach(entry -> all.add(entry.getKey(), entry.getValue()));
            definitions = all;
        }
        JsonObject legacy = object(profile(References.TRANSITIONS, Math.max(15, source)).get("models"));
        int count = 0;
        for (Path file : files(root.resolve("assets"))) {
            String path = relative(root, file);
            if (!path.matches("assets/[^/]+/models/item/[^/]+\\.json")) {
                continue;
            }
            String namespace = path.split("/")[1];
            String name = file.getFileName().toString().replaceFirst("\\.json$", "");
            if (namespace.equals("minecraft") && isSpecial(name)) {
                continue;
            }
            Path output = root.resolve("assets/" + namespace + "/items/" + name + ".json");
            if (Files.exists(output)) {
                continue;
            }
            JsonObject model = read(file, report);
            if (model == null || name.startsWith("template_") || name.matches(".*_(?:pulling_[0-9]+|[0-9]{2}|cast|trim)$")) {
                continue;
            }
            String base = namespace + ":item/" + name;
            JsonObject definition = namespace.equals("minecraft") ? object(definitions.get(name)).deepCopy() : new JsonObject();
            JsonArray overrides = array(model.get("overrides"));
            if (definition.isEmpty()) {
                definition = wrap(modelNode(base));
            }
            Map<String, String> aliases = new HashMap<>();
            JsonArray official = array(object(legacy.get(name)).get("overrides"));
            for (var sample : official) {
                JsonObject rule = object(sample);
                String id = ResourceRules.qualify(string(rule.get("model")), "minecraft");
                JsonObject predicate = object(rule.get("predicate"));
                for (int i = overrides.size() - 1; i >= 0; i--) {
                    JsonObject custom = object(overrides.get(i));
                    boolean matches = object(custom.get("predicate")).entrySet().stream().allMatch(entry -> {
                        double threshold = decimal(entry.getValue(), Double.POSITIVE_INFINITY);
                        return threshold <= decimal(predicate.get(entry.getKey()), 0) + 1e-9;
                    });
                    String alternate = string(custom.get("model"));
                    if (matches && ResourceRules.validId(alternate)) {
                        aliases.put(id, ResourceRules.qualify(alternate, namespace));
                        break;
                    }
                }
            }
            if (!aliases.isEmpty()) {
                definition = object(mapStrings(definition, value -> aliases.getOrDefault(value, value)));
            }
            if (overrides.size() > 0) {
                JsonObject end = object(definition.get("model"));
                JsonArray entries = new JsonArray();
                for (var custom : overrides) {
                    JsonObject rule = object(custom);
                    JsonObject predicate = object(rule.get("predicate"));
                    String alternate = string(rule.get("model"));
                    if (predicate.size() == 1 && predicate.has("custom_model_data") && ResourceRules.validId(alternate)
                            && Double.isFinite(decimal(predicate.get("custom_model_data"), Double.NaN))) {
                        JsonObject entry = new JsonObject();
                        entry.add("threshold", predicate.get("custom_model_data"));
                        entry.add("model", modelNode(ResourceRules.qualify(alternate, namespace)));
                        entries.add(entry);
                    }
                }
                if (entries.size() > 0) {
                    JsonObject dispatch = new JsonObject();
                    dispatch.addProperty("type", "minecraft:range_dispatch");
                    dispatch.addProperty("property", "minecraft:custom_model_data");
                    dispatch.add("entries", entries);
                    dispatch.add("fallback", end);
                    definition.add("model", dispatch);
                }
                if (aliases.isEmpty() && entries.size() < overrides.size()) {
                    report.warn("物品的部分旧版状态保存在原模型中：" + name);
                }
            }
            count += writeIfChanged(root, output, definition, report);
        }
        if (count > 0) {
            report.changed("生成 " + count + " 份新版独立物品定义。");
        }
    }

    private static void downgrade(Path root, int target, ConversionReport report) throws IOException {
        int count = 0;
        for (Path path : files(root.resolve("assets"))) {
            String relative = relative(root, path);
            if (!relative.matches("assets/[^/]+/items/[^/]+\\.json")) {
                continue;
            }
            String namespace = relative.split("/")[1];
            String name = path.getFileName().toString().replaceFirst("\\.json$", "");
            if (namespace.equals("minecraft") && isSpecial(name)) {
                continue;
            }
            String local = namespace + ":item/" + name;
            JsonObject definition = read(path, report);
            if (definition == null) {
                continue;
            }
            var model = object(definition.get("model"));
            var fallback = model;
            var range = array(model.get("entries"));
            boolean custom = string(model.get("property")).replaceFirst("^minecraft:", "").equals("custom_model_data");
            if (custom) {
                fallback = object(model.get("fallback"));
            }
            String base = string(fallback.get("model"));
            if (!ResourceRules.validId(base)) {
                continue;
            }
            Path output = ResourceRules.modelPath(root, local, namespace);
            JsonObject old = read(output, report);
            JsonObject result = old == null ? new JsonObject() : old.deepCopy();
            if (!ResourceRules.qualify(base, namespace).equals(local)) {
                result = new JsonObject();
                result.addProperty("parent", ResourceRules.qualify(base, namespace));
            }
            if (custom && target >= 4) {
                JsonArray overrides = array(result.get("overrides")).deepCopy();
                for (var row : range) {
                    JsonObject entry = object(row);
                    String alternate = string(object(entry.get("model")).get("model"));
                    if (ResourceRules.validId(alternate) && Double.isFinite(decimal(entry.get("threshold"), Double.NaN))) {
                        JsonObject override = new JsonObject();
                        JsonObject predicates = new JsonObject();
                        predicates.add("custom_model_data", entry.get("threshold"));
                        override.add("predicate", predicates);
                        override.addProperty("model", alternate);
                        if (!overrides.contains(override)) {
                            overrides.add(override);
                        }
                    }
                }
                result.add("overrides", overrides);
            }
            if (!result.isEmpty()) {
                count += writeIfChanged(root, output, result, report);
            }
        }
        if (count > 0) {
            report.changed("还原了 " + count + " 份旧式物品模型。");
        }
    }

    private static double decimal(JsonElement value, double fallback) {
        return value instanceof JsonPrimitive number && number.isNumber() ? number.getAsDouble() : fallback;
    }

    private static JsonObject profile(JsonObject profiles, int format) {
        int best = 0;
        for (String key : profiles.keySet()) {
            int candidate = Integer.parseInt(key);
            if (candidate <= format && candidate > best) {
                best = candidate;
            }
        }
        return object(profiles.get(Integer.toString(best)));
    }
}
