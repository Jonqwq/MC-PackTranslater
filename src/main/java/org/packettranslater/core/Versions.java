package org.packettranslater.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.List;

import static org.packettranslater.core.PackJson.*;

public final class Versions {
    public record Profile(String id, int major, int minor, String kind) {
        boolean coloredBeds() {
            return major > 3 || major == 3 && id.startsWith("1.12");
        }

        boolean flatSkullIcons() {
            return id.startsWith("1.7.");
        }

        JsonArray format() {
            JsonArray result = new JsonArray();
            result.add(major);
            result.add(minor);
            return result;
        }
    }

    public static final String DEFAULT_TARGET = "26.4";
    public static final List<Profile> ALL = data("versions").getAsJsonArray().asList().stream().map(entry -> {
        JsonObject version = entry.getAsJsonObject();
        JsonArray format = version.getAsJsonArray("format");
        return new Profile(string(version.get("id")), format.get(0).getAsInt(), format.get(1).getAsInt(),
                string(version.get("kind")));
    }).toList();

    private Versions() {}

    public static Profile get(String id) {
        return ALL.stream().filter(profile -> profile.id.equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("不支持的 Minecraft 版本：" + id + "，请使用 --versions 查看"));
    }

    static int major(JsonObject pack) {
        int direct = number(pack.get("pack_format"), 0);
        if (direct > 0) {
            return direct;
        }
        JsonElementRange max = JsonElementRange.read(pack, "max_format");
        return max.major > 0 ? max.major : JsonElementRange.read(pack, "min_format").major;
    }

    private record JsonElementRange(int major) {
        static JsonElementRange read(JsonObject pack, String field) {
            var value = pack.get(field);
            JsonArray parts = array(value);
            return new JsonElementRange(parts.isEmpty() ? number(value, 0) : number(parts.get(0), 0));
        }
    }
}
