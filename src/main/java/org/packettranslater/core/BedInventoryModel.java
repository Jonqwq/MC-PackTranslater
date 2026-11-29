package org.packettranslater.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;

import static org.packettranslater.core.PackJson.*;

final class BedInventoryModel {
    private BedInventoryModel() {}

    static void fit(List<JsonObject> hierarchy, JsonObject model, ConversionReport report) {
        if (hierarchy.stream().noneMatch(entry -> string(entry.get("parent")).replaceFirst("^minecraft:", "").equals("block/bed_inventory"))) {
            return;
        }
        JsonArray elements = hierarchy.stream().filter(entry -> entry.has("elements"))
                .map(entry -> array(entry.get("elements"))).findFirst().orElse(new JsonArray());
        JsonObject gui = hierarchy.stream().map(entry -> object(entry.get("display")))
                .filter(entry -> entry.has("gui")).map(entry -> object(entry.get("gui"))).findFirst().orElse(new JsonObject());
        double[] currentRotation = coordinates(gui.get("rotation"), 0);
        double[] currentBounds = bounds(elements, currentRotation, coordinates(gui.get("scale"), 1),
                coordinates(gui.get("translation"), 0));
        if (Math.abs(Math.sin(Math.toRadians(currentRotation[0]))) > 0.1
                && currentBounds[0] >= -7.75 && currentBounds[1] >= -7.75
                && currentBounds[2] <= 7.75 && currentBounds[3] <= 7.75) {
            return;
        }
        double[] rotation = {30, 225, 0};
        double[] fitted = bounds(elements, rotation, new double[]{1, 1, 1}, new double[3]);
        double span = Math.max(fitted[2] - fitted[0], fitted[3] - fitted[1]);
        if (!Double.isFinite(span) || span <= 0) {
            return;
        }
        double scale = 14 / span;
        JsonObject updated = new JsonObject();
        updated.add("rotation", vector(rotation));
        updated.add("scale", vector(scale, scale, scale));
        updated.add("translation", vector(-(fitted[0] + fitted[2]) * scale / 2,
                -(fitted[1] + fitted[3]) * scale / 2, 0));
        JsonObject display = object(model.get("display"));
        display.add("gui", updated);
        model.add("display", display);
        report.changed("修正旧版立体床图标的 GUI 视角和居中。");
    }

    private static double[] bounds(JsonArray elements, double[] rotation, double[] scale, double[] move) {
        double[] bounds = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (JsonElement element : elements) {
            JsonObject cube = object(element);
            double[] from = coordinates(cube.get("from"), 0);
            double[] to = coordinates(cube.get("to"), 0);
            JsonObject cubeRotation = object(cube.get("rotation"));
            for (int corner = 0; corner < 8; corner++) {
                double[] point = new double[3];
                for (int axis = 0; axis < 3; axis++) {
                    point[axis] = (corner & (1 << axis)) == 0 ? from[axis] : to[axis];
                }
                String axis = string(cubeRotation.get("axis"));
                if (axis.length() == 1 && "xyz".contains(axis) && cubeRotation.get("angle") instanceof com.google.gson.JsonPrimitive angle
                        && angle.isNumber()) {
                    double[] origin = coordinates(cubeRotation.get("origin"), 8);
                    for (int i = 0; i < 3; i++) {
                        point[i] -= origin[i];
                    }
                    rotate(point, "xyz".indexOf(axis), angle.getAsDouble());
                    for (int i = 0; i < 3; i++) {
                        point[i] += origin[i];
                    }
                }
                for (int i = 0; i < 3; i++) {
                    point[i] = (point[i] - 8) * scale[i];
                }
                for (int i = 2; i >= 0; i--) {
                    rotate(point, i, rotation[i]);
                }
                for (int i = 0; i < 2; i++) {
                    bounds[i] = Math.min(bounds[i], point[i] + move[i]);
                    bounds[i + 2] = Math.max(bounds[i + 2], point[i] + move[i]);
                }
            }
        }
        return bounds;
    }

    private static double[] coordinates(JsonElement value, double fallback) {
        JsonArray vector = array(value);
        double[] out = {fallback, fallback, fallback};
        for (int i = 0; i < Math.min(3, vector.size()); i++) {
            if (vector.get(i) instanceof com.google.gson.JsonPrimitive coordinate && coordinate.isNumber()) {
                out[i] = coordinate.getAsDouble();
            }
        }
        return out;
    }

    private static void rotate(double[] point, int axis, double angle) {
        int a = (axis + 1) % 3;
        int b = (axis + 2) % 3;
        double c = Math.cos(Math.toRadians(angle));
        double s = Math.sin(Math.toRadians(angle));
        double first = point[a];
        point[a] = c * first - s * point[b];
        point[b] = s * first + c * point[b];
    }

    private static JsonArray vector(double... coordinates) {
        JsonArray result = new JsonArray();
        for (double value : coordinates) {
            result.add(value);
        }
        return result;
    }
}
