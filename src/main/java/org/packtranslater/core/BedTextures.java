package org.packtranslater.core;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;

import static org.packtranslater.core.PackFiles.backup;
import static org.packtranslater.core.PackFiles.files;
import static org.packtranslater.core.PackImages.*;

/** UV conversion based on Fast Pack's GPL-3.0-only beds.rs. */
final class BedTextures {
    private enum Part { HEAD_TOP, HEAD_SIDE, HEAD_END, FEET_TOP, FEET_SIDE, FEET_END }
    private static final Part[] PARTS = Part.values();
    private record Vec(double x, double y, double z) {
        Vec plus(Vec other) {
            return new Vec(x + other.x, y + other.y, z + other.z);
        }
    }
    private record Leg(Vec origin, int turns, int v, boolean head) {}
    private record Region(int u, int v, int width, int height) {}
    private record Sample(Part part, int x, int y, boolean inner) {}
    private static final List<Leg> LEGS = List.of(
            new Leg(new Vec(0, 6, 0), 1, 6, true),
            new Leg(new Vec(-16, 6, 0), 2, 18, true),
            new Leg(new Vec(0, 6, -16), 0, 0, false),
            new Leg(new Vec(-16, 6, -16), 3, 12, false));

    private enum Face {
        DOWN, UP, WEST, NORTH, EAST, SOUTH;

        Region region(int u, int v, int width, int height, int depth) {
            return switch (this) {
                case DOWN -> new Region(u + depth, v, width, depth);
                case UP -> new Region(u + depth + width, v, width, depth);
                case WEST -> new Region(u, v + depth, depth, height);
                case NORTH -> new Region(u + depth, v + depth, width, height);
                case EAST -> new Region(u + depth + width, v + depth, depth, height);
                case SOUTH -> new Region(u + 2 * depth + width, v + depth, width, height);
            };
        }

        Vec point(double x, double y, int width, int height, int depth) {
            return switch (this) {
                case DOWN -> new Vec(x, 0, depth - y);
                case UP -> new Vec(x, height, depth - y);
                case WEST -> new Vec(0, y, depth - x);
                case NORTH -> new Vec(x, y, 0);
                case EAST -> new Vec(width, y, x);
                case SOUTH -> new Vec(width - x, y, depth);
            };
        }

        Vec normal() {
            return switch (this) {
                case DOWN -> new Vec(0, -1, 0);
                case UP -> new Vec(0, 1, 0);
                case WEST -> new Vec(-1, 0, 0);
                case NORTH -> new Vec(0, 0, -1);
                case EAST -> new Vec(1, 0, 0);
                case SOUTH -> new Vec(0, 0, 1);
            };
        }
    }

    private BedTextures() {}

    static void migrate(Path root, Versions.Profile target, ConversionReport report) throws IOException {
        Path textures = root.resolve("assets/minecraft/textures");
        Path red = textures.resolve("entity/bed/red.png");
        if (target.coloredBeds()) {
            upgrade(root, textures, red, target, report);
        } else {
            downgrade(textures, red, report);
        }
    }

    private static void upgrade(Path root, Path textures, Path red, Versions.Profile target,
                                ConversionReport report) throws IOException {
        EnumMap<Part, BufferedImage> parts = new EnumMap<>(Part.class);
        boolean animated = false;
        for (Part part : Part.values()) {
            String name = fileName(part);
            for (String directory : target.major() >= 4 ? List.of("block", "blocks") : List.of("blocks", "block")) {
                Path file = textures.resolve(directory + "/" + name);
                if (!Files.isRegularFile(file)) {
                    file = textures.resolve(directory + "/" + name.substring(4, name.length() - 4) + "_bed.png");
                }
                if (Files.isRegularFile(file)) {
                    parts.put(part, image(file));
                    animated |= Files.isRegularFile(file.resolveSibling(file.getFileName() + ".mcmeta"));
                    break;
                }
            }
        }
        if (parts.isEmpty()) {
            return;
        }
        if (Files.isRegularFile(red) && Files.isRegularFile(red.resolveSibling("red.png.mcmeta"))) {
            return;
        }
        if (!parts.containsKey(Part.HEAD_TOP) || !parts.containsKey(Part.FEET_TOP)
                || parts.values().stream().anyMatch(part -> part.getHeight() < part.getWidth())) {
            if (!Files.isRegularFile(red)) {
                report.warn("旧床分面缺少有效的床头或床尾顶面，已保留源贴图。");
            }
            return;
        }
        int scale = parts.values().stream().mapToInt(part -> (part.getWidth() + 15) / 16).max().orElseThrow();
        int size = 16 * scale;
        parts.replaceAll((part, source) -> resize(source, 0, 0, source.getWidth(), source.getWidth(), size, size));
        BufferedImage wood = oak(textures, size, scale);
        boolean repair = Files.isRegularFile(red);
        if (repair && !same(image(red), previousAtlas(parts, wood, scale))) {
            return;
        }
        BufferedImage atlas = blank(64 * scale, 64 * scale);
        copyCube(atlas, parts, wood, true, null, 0, 0, scale, false);
        copyCube(atlas, parts, wood, false, null, 0, 22, scale, false);
        for (Leg leg : LEGS) {
            copyCube(atlas, parts, wood, leg.head, leg, 50, leg.v, scale, false);
        }
        if (repair) {
            backup(root, red);
        }
        png(red, atlas);
        report.changed(repair ? "修复旧版 Fast Pack 生成的错位床 UV。" : "按实体 UV 重建红床的床头、床尾和床腿。");
        if (animated) {
            report.warn("床图集使用分面首帧。原始分面及动画元数据仍在包内。");
        }
    }

    private static void downgrade(Path textures, Path red, ConversionReport report) throws IOException {
        Path source = red;
        if (!Files.isRegularFile(source)) {
            source = files(red.getParent()).stream().filter(path -> path.getFileName().toString().endsWith(".png"))
                    .filter(path -> path.getParent().equals(red.getParent())).findFirst().orElse(null);
        }
        if (source == null) {
            return;
        }
        BufferedImage atlas = image(source);
        if (atlas.getWidth() % 64 != 0 || atlas.getHeight() < atlas.getWidth()) {
            report.warn("不能从尺寸不符的床图集提取旧版分面：" + source.getFileName());
            return;
        }
        int scale = atlas.getWidth() / 64;
        EnumMap<Part, BufferedImage> parts = new EnumMap<>(Part.class);
        for (Part part : Part.values()) {
            parts.put(part, blank(16 * scale, 16 * scale));
        }
        copyCube(atlas, parts, null, true, null, 0, 0, scale, true);
        copyCube(atlas, parts, null, false, null, 0, 22, scale, true);
        for (Leg leg : LEGS) {
            copyCube(atlas, parts, null, leg.head, leg, 50, leg.v, scale, true);
        }
        int count = 0;
        for (Part part : Part.values()) {
            Path output = textures.resolve("blocks/" + fileName(part));
            if (!Files.exists(output)) {
                png(output, parts.get(part));
                count++;
            }
        }
        if (count > 0) {
            report.changed("从 " + source.getFileName() + " 提取了 " + count + " 张旧版床分面。");
        }
    }

    private static void copyCube(BufferedImage atlas, EnumMap<Part, BufferedImage> parts, BufferedImage wood,
                                 boolean head, Leg leg, int u, int v, int scale, boolean reverse) {
        int width = leg == null ? 16 : 3;
        int depth = leg == null ? 6 : 3;
        int offset = head ? 0 : 3;
        for (Face face : Face.values()) {
            Region region = face.region(u, v, width, width, depth);
            Vec normal = leg == null ? face.normal() : rotate(face.normal(), leg.turns);
            for (int y = 0; y < region.height * scale; y++) {
                for (int x = 0; x < region.width * scale; x++) {
                    Vec point = face.point((x + 0.5) / scale, (y + 0.5) / scale, width, width, depth);
                    if (leg != null) {
                        point = rotate(point.plus(leg.origin), leg.turns);
                    }
                    Sample pixel = sample(point, normal, head, leg != null, offset, scale);
                    int ax = region.u * scale + x;
                    int ay = region.v * scale + y;
                    if (reverse) {
                        // The old side texture is shared by both sides. Use the west face of each half.
                        if (pixel.part != null && (pixel.part.ordinal() % 3 != 1 || normal.x > 0)) {
                            parts.get(pixel.part).setRGB(pixel.x, pixel.y, atlas.getRGB(ax, ay));
                        }
                    } else if (!pixel.inner) {
                        BufferedImage texture = pixel.part == null ? wood : parts.getOrDefault(pixel.part, wood);
                        atlas.setRGB(ax, ay, texture.getRGB(pixel.x, pixel.y));
                    }
                }
            }
        }
    }

    private static Sample sample(Vec point, Vec normal, boolean head, boolean leg, int offset, int scale) {
        double worldX = 16 - point.x;
        double worldY = 9 - point.z;
        double worldZ = 16 - point.y;
        if (normal.z < 0 && !leg) {
            return at(PARTS[offset], worldZ, worldX, scale);
        }
        if (normal.z != 0) {
            return at(null, worldX, 16 - worldZ, scale);
        }
        if (normal.x != 0) {
            return at(PARTS[offset + 1], worldZ, 16 - worldY, scale);
        }
        if (leg || head && normal.y < 0 || !head && normal.y > 0) {
            return at(PARTS[offset + 2], normal.y < 0 ? worldX : 16 - worldX, 16 - worldY, scale);
        }
        return new Sample(null, 0, 0, true);
    }

    private static Sample at(Part part, double x, double y, int scale) {
        int limit = 16 * scale - 1;
        return new Sample(part, Math.max(0, Math.min((int) Math.floor(x * scale), limit)),
                Math.max(0, Math.min((int) Math.floor(y * scale), limit)), false);
    }

    private static Vec rotate(Vec point, int turns) {
        double x = point.x;
        double y = point.y;
        double z = point.z;
        return switch (turns) {
            case 0 -> new Vec(x, -z, y);
            case 1 -> new Vec(z, x, y);
            case 2 -> new Vec(-x, z, y);
            default -> new Vec(-z, -x, y);
        };
    }

    private static BufferedImage oak(Path textures, int size, int scale) throws IOException {
        for (String name : List.of("block/oak_planks.png", "blocks/planks_oak.png")) {
            Path file = textures.resolve(name);
            if (Files.isRegularFile(file)) {
                BufferedImage source = image(file);
                int frame = Math.min(source.getWidth(), source.getHeight());
                return resize(source, 0, 0, frame, frame, size, size);
            }
        }
        BufferedImage wood = blank(size, size);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                wood.setRGB(x, y, 0xff006e41 | (142 + (x / scale + y / scale) % 4 * 3) << 16);
            }
        }
        return wood;
    }

    private static BufferedImage previousAtlas(EnumMap<Part, BufferedImage> parts, BufferedImage wood, int s) {
        BufferedImage atlas = blank(64 * s, 64 * s);
        for (int half = 0; half < 2; half++) {
            int y = 22 * half;
            BufferedImage top = parts.get(Part.values()[3 * half]);
            BufferedImage side = parts.get(Part.values()[3 * half + 1]);
            side = side == null ? resize(wood, 0, 0, 16 * s, 16 * s, 16 * s, 6 * s)
                    : side.getSubimage(0, 7 * s, 16 * s, 6 * s);
            BufferedImage end = parts.get(Part.values()[3 * half + 2]);
            end = end == null ? side : end.getSubimage(0, 7 * s, 16 * s, 6 * s);
            for (int row = 0; row < 16 * s; row++) {
                for (int x = 0; x < 16 * s; x++) {
                    atlas.setRGB(6 * s + x, (y + 6) * s + row, top.getRGB(16 * s - 1 - row, x));
                }
                for (int x = 0; x < 6 * s; x++) {
                    atlas.setRGB(x, (y + 6) * s + row, side.getRGB(row, 6 * s - 1 - x));
                    atlas.setRGB(22 * s + x, (y + 6) * s + row, side.getRGB(row, x));
                }
            }
            blit(wood, 0, 0, 16 * s, 16 * s, atlas, 28 * s, (y + 6) * s, false, false);
            blit(end, 0, 0, 16 * s, 6 * s, atlas, 6 * s, y * s, false, false);
            blit(end, 0, 0, 16 * s, 6 * s, atlas, 22 * s, y * s, false, false);
        }
        BufferedImage leg = resize(wood, 0, 0, 16 * s, 16 * s, 12 * s, 6 * s);
        for (int y = 0; y <= 18; y += 6) {
            blit(leg, 0, 0, 12 * s, 6 * s, atlas, 50 * s, y * s, false, false);
        }
        return atlas;
    }

    private static boolean same(BufferedImage a, BufferedImage b) {
        int w = a.getWidth();
        int h = a.getHeight();
        if (w != b.getWidth() || h != b.getHeight()) {
            return false;
        }
        for (int y = 0; y < h; y++) {
            if (!java.util.Arrays.equals(a.getRGB(0, y, w, 1, null, 0, w), b.getRGB(0, y, w, 1, null, 0, w))) {
                return false;
            }
        }
        return true;
    }

    private static String fileName(Part part) {
        return "bed_" + part.name().toLowerCase(java.util.Locale.ROOT) + ".png";
    }
}
