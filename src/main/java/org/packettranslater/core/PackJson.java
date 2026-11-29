package org.packettranslater.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

final class PackJson {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private PackJson() {}

    static JsonElement data(String name) {
        try (InputStream input = PackJson.class.getResourceAsStream("/fastpack/" + name + ".json")) {
            if (input == null) {
                throw new IllegalStateException("缺少内置数据 " + name);
            }
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("无法读取内置数据 " + name, e);
        }
    }

    static JsonObject object(JsonElement value) {
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    static JsonArray array(JsonElement value) {
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
    }

    static String string(JsonElement value) {
        return value instanceof JsonPrimitive primitive && primitive.isString() ? primitive.getAsString() : "";
    }

    static int number(JsonElement value, int fallback) {
        try {
            return value instanceof JsonPrimitive primitive && primitive.isNumber()
                    ? new java.math.BigDecimal(primitive.getAsString()).intValueExact() : fallback;
        } catch (ArithmeticException | NumberFormatException e) {
            return fallback;
        }
    }

    static JsonObject json(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return new JsonObject();
        }
        try (var reader = Files.newBufferedReader(file)) {
            JsonElement value = JsonParser.parseReader(reader);
            if (value.isJsonObject()) {
                return value.getAsJsonObject();
            }
            throw new IOException("预期 JSON 对象：" + file.getFileName());
        } catch (JsonParseException e) {
            throw new IOException("JSON 无法解析：" + file.getFileName(), e);
        }
    }

    static String pretty(Object value) {
        return JSON.toJson(value);
    }

    static void write(Path path, JsonElement value) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, pretty(value) + "\n");
    }

    static JsonElement mapStrings(JsonElement value, java.util.function.UnaryOperator<String> rewrite) {
        if (value instanceof JsonPrimitive primitive && primitive.isString()) {
            return new JsonPrimitive(rewrite.apply(primitive.getAsString()));
        }
        if (value instanceof JsonObject object) {
            JsonObject copy = new JsonObject();
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                copy.add(entry.getKey(), mapStrings(entry.getValue(), rewrite));
            }
            return copy;
        }
        if (value instanceof JsonArray array) {
            JsonArray copy = new JsonArray();
            for (JsonElement item : array) {
                copy.add(mapStrings(item, rewrite));
            }
            return copy;
        }
        return value;
    }

    static JsonObject read(Path path, ConversionReport report) {
        if (!Files.isRegularFile(path)) {
            return null;
        }
        try {
            return json(path);
        } catch (IOException e) {
            report.warn("保留无法解析的 JSON：" + path.getFileName());
            return null;
        }
    }

    static int writeIfChanged(Path root, Path path, JsonObject value, ConversionReport report) throws IOException {
        JsonObject current = read(path, report);
        if (value.equals(current) || current == null && Files.exists(path)) {
            return 0;
        }
        PackFiles.backup(root, path);
        write(path, value);
        return 1;
    }
}
