package org.packettranslater.cli;

import org.packettranslater.core.ConversionReport;
import org.packettranslater.core.PackConverter;
import org.packettranslater.core.Versions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

public final class CommandLine {
    private CommandLine() {}

    public static int run(String[] args) {
        try {
            execute(args);
            return 0;
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            System.err.println("转换失败：" + e.getMessage());
            return 1;
        }
    }

    private static void execute(String[] args) throws IOException {
        if (args.length == 0 || List.of(args).contains("--help") || List.of(args).contains("-h")) {
            System.out.print("""
                    PacketTranslater · Minecraft Java 资源包转换器
                    PacketTranslater <源 ZIP 或文件夹> [输出] [选项]
                      --from <版本|auto>     源版本，默认读取 pack.mcmeta
                      --to <版本>            目标版本，默认 26.4（快照别名）
                      --folder               导出为文件夹
                      --desc <文字>          修改资源包简介
                      --glint-color <RGB>    为已有附魔纹理着色（例如 FFFFFF）
                      --no-lowercase         跳过资源路径小写规范化
                      --no-lang              跳过语言文件的格式转换
                      --report-json <文件>   保存转换明细
                      --quiet                仅输出目标路径
                      --probe                识别源包并输出 JSON
                      --versions             列出版本和资源包格式
                      --help                 查看命令帮助
                    无参数时打开桌面窗口。
                    """);
            return;
        }

        String from = "auto";
        String to = Versions.DEFAULT_TARGET;
        String description = null;
        Integer glint = null;
        Path reportPath = null;
        boolean folder = false;
        boolean lowercase = true;
        boolean language = true;
        boolean quiet = false;
        boolean probe = false;
        boolean endOfOptions = false;
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String option = args[i];
            if (endOfOptions || !option.startsWith("-")) {
                paths.add(option);
                continue;
            }
            switch (option) {
                case "--" -> endOfOptions = true;
                case "--from" -> from = argument(args, ++i, option);
                case "--to" -> to = argument(args, ++i, option);
                case "--desc" -> description = argument(args, ++i, option);
                case "--glint-color" -> glint = color(argument(args, ++i, option));
                case "--report-json" -> reportPath = Path.of(argument(args, ++i, option));
                case "--folder" -> folder = true;
                case "--no-lowercase" -> lowercase = false;
                case "--no-lang" -> language = false;
                case "--quiet" -> quiet = true;
                case "--probe" -> probe = true;
                case "--versions" -> {
                    Versions.ALL.forEach(profile ->
                            System.out.printf("%s\t%d.%d%n", profile.id(), profile.major(), profile.minor()));
                    return;
                }
                default -> throw new IllegalArgumentException("未知参数 " + option + "，请使用 --help 查看");
            }
        }
        if (paths.isEmpty() || paths.size() > (probe ? 1 : 2)) {
            throw new IllegalArgumentException("请提供源资源包和可选输出路径");
        }
        Path input = Path.of(paths.get(0));
        if (probe) {
            System.out.println(PackConverter.probe(input).toJson());
            return;
        }
        Versions.Profile source = from.equals("auto") ? null : Versions.get(from);
        Versions.Profile target = Versions.get(to);
        Path output = paths.size() == 2 ? Path.of(paths.get(1)) : PackConverter.suggestOutput(input, to, folder);
        if (reportPath != null) {
            reportPath = PackConverter.validateOutput(input, reportPath);
            Path destination = PackConverter.validateOutput(input, output);
            if (reportPath.equals(destination) || reportPath.startsWith(destination) || destination.startsWith(reportPath)) {
                throw new IllegalArgumentException("报告路径与资源包输出路径冲突");
            }
        }
        PackConverter.Options options = new PackConverter.Options(source, target, folder, lowercase, language, description, glint);
        boolean showProgress = !quiet;
        ConversionReport report = PackConverter.convert(input, output, options, step -> {
            if (showProgress) {
                System.err.println(step);
            }
        });
        if (reportPath != null) {
            Files.createDirectories(reportPath.getParent());
            Files.writeString(reportPath, report.toJson() + "\n", StandardOpenOption.CREATE_NEW);
        }
        if (quiet) {
            System.out.println(report.output());
        } else {
            report.lines().forEach(System.out::println);
        }
    }

    private static String argument(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " 缺少参数值");
        }
        return args[index];
    }

    private static int color(String value) {
        String rgb = value.strip().replaceFirst("^#", "");
        if (rgb.matches("[0-9a-fA-F]{3}")) {
            rgb = rgb.replaceAll("(.)", "$1$1");
        }
        if (!rgb.matches("[0-9a-fA-F]{6}")) {
            throw new IllegalArgumentException("颜色应为 RGB 或 RRGGBB 十六进制");
        }
        return Integer.parseInt(rgb, 16);
    }
}
