package org.packettranslater.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static org.packettranslater.core.PackFiles.*;
import static org.packettranslater.core.PackJson.*;

final class ResourceRules {
    private static final JsonObject LEGACY_MODELS = data("legacy-models").getAsJsonObject();
    private static final Map<String, String> MODEL_ALIASES = new LinkedHashMap<>();
    private static final Map<String, String> REVERSE_MODELS = new LinkedHashMap<>();
    private static final Pattern RESOURCE_PATH = Pattern.compile("[a-z0-9_.-]+(?::[a-z0-9_./-]+)?|[a-z0-9_./-]+");
    private static final Pattern TEXTURE_FILE = Pattern.compile("assets/([^/]+)/textures/(blocks?|items?)/(.+)\\.png");
    private static final Pattern MODEL_FILE = Pattern.compile("assets/([^/]+)/models/(block|item)/(.+)\\.json");

    static {
        object(LEGACY_MODELS.get("aliases")).entrySet().forEach(entry ->
                MODEL_ALIASES.put(entry.getKey(), string(entry.getValue())));
        object(TextureNames.ITEMS.get("models")).entrySet().forEach(entry ->
                MODEL_ALIASES.put("minecraft:item/" + entry.getKey(), "minecraft:item/" + string(entry.getValue())));
        MODEL_ALIASES.forEach((from, to) -> REVERSE_MODELS.putIfAbsent(to, from));
    }

    private ResourceRules() {}

    static void migrate(Path root, int source, Versions.Profile target, boolean languages,
                        ConversionReport report) throws IOException {
        Map<String, String> textureAliases = new LinkedHashMap<>();
        int textureCount = 0;
        for (Path file : files(root.resolve("assets"))) {
            var match = TEXTURE_FILE.matcher(relative(root, file));
            if (!match.matches()) {
                continue;
            }
            String namespace = match.group(1);
            String reference = match.group(2) + "/" + match.group(3);
            String mapped = textureReference(namespace + ":" + reference, namespace, source, target.major());
            textureAliases.put(namespace + ":" + reference, mapped);
            if (mapped.equals(namespace + ":" + reference)) {
                continue;
            }
            Path destination = root.resolve("assets/" + namespace + "/textures/" + mapped.substring(mapped.indexOf(':') + 1) + ".png");
            if (copyMissing(file, destination)) {
                copyTextureMeta(file, destination);
                textureCount++;
            }
            if (target.major() >= 4 && namespace.equals("minecraft") && match.group(2).equals("items")) {
                for (var alias : array(object(TextureNames.ITEMS.get("aliases")).get(match.group(3)))) {
                    Path additional = root.resolve("assets/minecraft/textures/item/" + string(alias) + ".png");
                    if (copyMissing(file, additional)) {
                        copyTextureMeta(file, additional);
                        textureCount++;
                    }
                }
            }
        }
        if (textureCount > 0) {
            report.changed("适配了 " + textureCount + " 个纹理路径及其元数据。");
        }

        int modelCount = 0;
        for (Path file : files(root.resolve("assets"))) {
            String path = relative(root, file);
            String[] parts = path.split("/", 4);
            if (!path.endsWith(".json") || parts.length < 4
                    || !(parts[2].equals("models") || parts[2].equals("blockstates") || parts[2].equals("items"))) {
                continue;
            }
            JsonObject original;
            try {
                original = json(file);
            } catch (IOException e) {
                report.warn("保留无法解析的模型或物品定义：" + path);
                continue;
            }
            boolean upgrade = source < 4 && target.major() >= 4;
            boolean downgrade = source >= 4 && target.major() < 4;
            String namespace = parts[1];
            boolean blockstate = parts[2].equals("blockstates");
            JsonObject value = original.deepCopy();
            rewrite(value, namespace, blockstate, upgrade, downgrade, source, target.major(), textureAliases);
            if (blockstate && (upgrade || downgrade)) {
                JsonObject variants = object(value.get("variants"));
                var normal = variants.remove(upgrade ? "normal" : "");
                if (normal != null && !variants.has(upgrade ? "" : "normal")) {
                    variants.add(upgrade ? "" : "normal", normal);
                }
            }
            if (parts[2].equals("models") && (source == 1 && target.major() >= 2 || source >= 2 && target.major() == 1)) {
                rewriteDisplay(value, target.major() >= 2);
            }
            if (!value.equals(original)) {
                backup(root, file);
                write(file, value);
                modelCount++;
            }
            if (upgrade || downgrade) {
                var match = MODEL_FILE.matcher(path);
                if (match.matches() && namespace.equals("minecraft")) {
                    String from = namespace + ":" + match.group(2) + "/" + match.group(3);
                    String mapped = modelReference(from, namespace, false, upgrade, downgrade);
                    Path destination = modelPath(root, mapped, namespace);
                    if (destination != null && !destination.equals(file) && !Files.exists(destination)) {
                        write(destination, value);
                        modelCount++;
                    }
                }
            }
        }
        if (modelCount > 0) {
            report.changed("更新或迁移了 " + modelCount + " 份模型、方块状态和物品定义。");
        }
        if (languages) {
            languages(root, target, report);
        }
    }

    private static void rewrite(JsonElement element, String namespace, boolean blockstate,
                                boolean upgrade, boolean downgrade, int source, int target,
                                Map<String, String> aliases) {
        if (element instanceof JsonArray array) {
            array.forEach(value -> rewrite(value, namespace, blockstate, upgrade, downgrade, source, target, aliases));
        } else if (element instanceof JsonObject object) {
            for (var field : object.entrySet()) {
                String name = field.getKey();
                String resource = string(field.getValue());
                if (name.equals("textures") && field.getValue() instanceof JsonObject textures) {
                    field.setValue(mapStrings(textures, id -> aliases.getOrDefault(qualify(id, namespace),
                            textureReference(id, namespace, source, target))));
                } else if (name.equals("texture") && !resource.isEmpty()) {
                    field.setValue(new JsonPrimitive(aliases.getOrDefault(qualify(resource, namespace),
                            textureReference(resource, namespace, source, target))));
                } else if ((name.equals("parent") || name.equals("model") || name.equals("base")) && !resource.isEmpty()) {
                    field.setValue(new JsonPrimitive(modelReference(resource, namespace, blockstate && name.equals("model"),
                            upgrade, downgrade)));
                } else {
                    rewrite(field.getValue(), namespace, blockstate, upgrade, downgrade, source, target, aliases);
                }
            }
        }
    }

    private static String textureReference(String id, String namespace, int source, int target) {
        if (!validId(id)) {
            return id;
        }
        String qualified = qualify(id, namespace);
        String ns = qualified.substring(0, qualified.indexOf(':'));
        String texture = qualified.substring(qualified.indexOf(':') + 1);
        int slash = texture.indexOf('/');
        if (slash < 0) {
            return id;
        }
        String folder = texture.substring(0, slash);
        if (!(folder.equals("blocks") || folder.equals("block") || folder.equals("items") || folder.equals("item"))) {
            return id;
        }
        String kind = folder.replaceFirst("s$", "");
        String stem = texture.substring(slash + 1);
        boolean modern = target >= 4;
        if (ns.equals("minecraft") && modern != folder.equals(kind)) {
            stem = TextureNames.map(stem, kind, modern);
        }
        if (ns.equals("minecraft")) {
            stem = renameBoundary(stem, "grass_path", "dirt_path", 7, source, target);
            stem = renameBoundary(stem, "grass_path_side", "dirt_path_side", 7, source, target);
            stem = renameBoundary(stem, "grass_path_top", "dirt_path_top", 7, source, target);
            stem = renameBoundary(stem, "grass", "short_grass", 22, source, target);
            stem = renameBoundary(stem, "broken_elytra", "elytra_broken", 46, source, target);
            if (target < 4 && source >= 4 && kind.equals("block") && stem.equals("grass")) {
                stem = "tallgrass";
            }
        }
        String mapped = (modern ? kind : kind + "s") + "/" + stem;
        return mapped.equals(texture) ? id : ns + ":" + mapped;
    }

    private static String renameBoundary(String stem, String old, String modern, int boundary, int source, int target) {
        if (source < boundary && target >= boundary && stem.equals(old)) {
            return modern;
        }
        return target < boundary && stem.equals(modern) ? old : stem;
    }

    private static String modelReference(String id, String namespace, boolean state, boolean upgrade, boolean downgrade) {
        if (!validId(id) || !upgrade && !downgrade) {
            return id;
        }
        String qualified = qualify(state && !id.contains("/") ? id.replaceFirst("(^|:)([^:]+)$", "$1block/$2") : id, namespace);
        if (upgrade && (id.equals("builtin/generated") || id.equals("minecraft:builtin/generated"))) {
            return "minecraft:item/generated";
        }
        if (upgrade && (id.equals("builtin/handheld") || id.equals("minecraft:builtin/handheld"))) {
            return "minecraft:item/handheld";
        }
        String mapped = (upgrade ? MODEL_ALIASES : REVERSE_MODELS).getOrDefault(qualified, qualified);
        if (downgrade && state && mapped.startsWith("minecraft:block/")) {
            return mapped.substring("minecraft:block/".length());
        }
        if (!mapped.equals(qualified) || upgrade && state && !id.contains("/")) {
            return mapped;
        }
        return id;
    }

    private static void rewriteDisplay(JsonObject model, boolean upgrade) {
        JsonObject display = object(model.get("display"));
        for (String name : new String[]{"firstperson", "thirdperson"}) {
            if (upgrade && display.has(name)) {
                JsonElement motion = display.remove(name);
                if (!display.has(name + "_righthand")) {
                    display.add(name + "_righthand", motion);
                }
            } else if (!upgrade && display.has(name + "_righthand") && !display.has(name)) {
                display.add(name, display.get(name + "_righthand").deepCopy());
            }
        }
        String parent = string(model.get("parent")).replaceFirst("^minecraft:", "");
        if (!upgrade && (parent.equals("item/generated") || parent.equals("item/handheld"))) {
            model.addProperty("parent", "builtin/generated");
        } else if (upgrade && parent.equals("builtin/generated")) {
            model.addProperty("parent", "minecraft:item/generated");
        }
    }

    static boolean validId(String id) {
        if (!RESOURCE_PATH.matcher(id).matches()) {
            return false;
        }
        String[] fields = id.split(":", -1);
        if (fields.length == 2 && (fields[0].equals(".") || fields[0].equals(".."))) {
            return false;
        }
        for (String part : fields[fields.length - 1].split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                return false;
            }
        }
        return true;
    }

    static String qualify(String id, String namespace) {
        return id.contains(":") ? id : namespace + ":" + id;
    }

    static JsonObject modelNode(String id) {
        JsonObject node = new JsonObject();
        node.addProperty("type", "minecraft:model");
        node.addProperty("model", id);
        return node;
    }

    static JsonObject wrap(JsonObject node) {
        JsonObject result = new JsonObject();
        result.add("model", node);
        return result;
    }

    static Path modelPath(Path root, String id, String namespace) {
        if (!validId(id)) {
            return null;
        }
        String[] fields = qualify(id, namespace).split(":", 2);
        return root.resolve("assets").resolve(fields[0]).resolve("models").resolve(fields[1] + ".json");
    }

    private static void languages(Path root, Versions.Profile target, ConversionReport report) throws IOException {
        int count = 0;
        for (Path file : files(root.resolve("assets"))) {
            String path = relative(root, file);
            if (!path.matches("assets/[^/]+/lang/[^/]+\\.(lang|json)")) {
                continue;
            }
            String filename = file.getFileName().toString();
            String locale = filename.substring(0, filename.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            boolean json = filename.endsWith(".json");
            boolean modern = target.major() >= 4;
            if (target.major() == 1 && locale.contains("_")) {
                String[] parts = locale.split("_", 2);
                locale = parts[0] + "_" + parts[1].toUpperCase(Locale.ROOT);
            }
            Path output = file.resolveSibling(locale + (modern ? ".json" : ".lang"));
            if (Files.exists(output) && (!Files.isSameFile(file, output) || filename.equals(output.getFileName().toString()))) {
                continue;
            }
            if (json == modern) {
                Path temp = Files.createTempFile(output.getParent(), ".lang-", ".tmp");
                Files.move(file, temp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.move(temp, output);
            } else if (modern) {
                JsonObject values = new JsonObject();
                for (String line : Files.readAllLines(file)) {
                    int delimiter = line.indexOf('=');
                    if (delimiter > 0 && !line.stripLeading().startsWith("#")) {
                        values.addProperty(line.substring(0, delimiter).strip(), line.substring(delimiter + 1));
                    }
                }
                write(output, values);
            } else {
                JsonObject values;
                try {
                    values = json(file);
                } catch (IOException e) {
                    report.warn("保留无法解析的语言文件：" + path);
                    continue;
                }
                StringBuilder text = new StringBuilder();
                for (var entry : new TreeMap<>(values.asMap()).entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) {
                        text.append(entry.getKey()).append('=')
                                .append(entry.getValue().getAsString().replace("\r", "").replace("\n", "\\n")).append('\n');
                    }
                }
                Files.writeString(output, text);
            }
            count++;
        }
        if (count > 0) {
            report.changed("转换了 " + count + " 份语言文件。");
        }
    }
}
