package org.packettranslater.core;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class PackImages {
    private PackImages() {}

    static BufferedImage image(Path file) throws IOException {
        BufferedImage image = ImageIO.read(file.toFile());
        if (image == null) {
            throw new IOException("无法解码图片：" + file.getFileName());
        }
        return image;
    }

    static BufferedImage blank(int width, int height) {
        return new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    }

    static void png(Path path, BufferedImage image) throws IOException {
        Files.createDirectories(path.getParent());
        if (!ImageIO.write(image, "png", path.toFile())) {
            throw new IOException("无法写出 PNG：" + path.getFileName());
        }
    }

    static void blit(BufferedImage from, int sx, int sy, int width, int height,
                     BufferedImage to, int dx, int dy, boolean flipX, boolean flipY) {
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int px = sx + (flipX ? width - 1 - x : x);
                int py = sy + (flipY ? height - 1 - y : y);
                to.setRGB(dx + x, dy + y, from.getRGB(px, py));
            }
        }
    }

    static BufferedImage resize(BufferedImage from, int sx, int sy, int width, int height, int outWidth, int outHeight) {
        BufferedImage output = blank(outWidth, outHeight);
        for (int y = 0; y < outHeight; y++) {
            for (int x = 0; x < outWidth; x++) {
                output.setRGB(x, y, from.getRGB(sx + (int) ((2L * x + 1) * width / (2L * outWidth)),
                        sy + (int) ((2L * y + 1) * height / (2L * outHeight))));
            }
        }
        return output;
    }
}
