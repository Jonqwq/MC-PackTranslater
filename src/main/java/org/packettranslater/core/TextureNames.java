package org.packettranslater.core;

import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static org.packettranslater.core.PackJson.*;

final class TextureNames {
    record Rule(Pattern pattern, String replacement) {}
    static final JsonObject TABLES = data("tables").getAsJsonObject();
    static final JsonObject ITEMS = data("legacy-items").getAsJsonObject();
    static final JsonObject BLOCKS = data("legacy-blocks").getAsJsonObject();
    private static final Map<String, String> OLD_ITEM_NAMES = new LinkedHashMap<>();
    private static final Map<String, java.util.List<Rule>> RULES = new LinkedHashMap<>();

    static {
        object(ITEMS.get("items")).entrySet().forEach(entry -> OLD_ITEM_NAMES.putIfAbsent(string(entry.getValue()), entry.getKey()));
        object(ITEMS.get("aliases")).entrySet().forEach(entry ->
                array(entry.getValue()).forEach(alias -> OLD_ITEM_NAMES.putIfAbsent(string(alias), entry.getKey())));
        for (String key : new String[]{"block_rules", "item_rules", "inv_block_rules", "inv_item_rules"}) {
            RULES.put(key, array(TABLES.get(key)).asList().stream().map(rule -> {
                var fields = rule.getAsJsonArray();
                String replacement = string(fields.get(1)).replaceAll("\\$\\{(\\d+)\\}", "\\$$1");
                return new Rule(Pattern.compile(string(fields.get(0))), replacement);
            }).toList());
        }
    }

    private TextureNames() {}

    static String map(String stem, String kind, boolean upgrade) {
        if (stem.isEmpty() || stem.contains("/")) {
            return stem;
        }
        String name = stem.toLowerCase(Locale.ROOT);
        boolean block = kind.equals("block");
        String mapped;
        if (block) {
            JsonObject names = object(BLOCKS.get(upgrade ? "aliases" : "inverse"));
            if (names.has(name)) {
                return string(names.get(name));
            }
        } else {
            mapped = upgrade ? string(object(ITEMS.get("items")).get(name)) : OLD_ITEM_NAMES.getOrDefault(name, "");
            if (!mapped.isEmpty()) {
                return mapped;
            }
        }
        if (upgrade) {
            name = name.replace("big_oak", "dark_oak").replaceFirst("(^|_)silver$", "$1light_gray");
        }
        mapped = string(object(TABLES.get((upgrade ? "explicit_" : "inv_") + kind)).get(name));
        if (mapped.isEmpty()) {
            mapped = name;
            for (Rule rule : RULES.get((upgrade ? "" : "inv_") + kind + "_rules")) {
                var matcher = rule.pattern.matcher(name);
                if (matcher.matches()) {
                    mapped = matcher.replaceFirst(rule.replacement);
                    break;
                }
            }
        }
        if (upgrade || mapped.equals(name)) {
            return mapped;
        }
        return mapped.replace("dark_oak", "big_oak").replaceFirst("(^|_)light_gray$", "$1silver");
    }
}
