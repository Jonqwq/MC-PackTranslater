package org.packettranslater.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class ConversionReport {
    private final int sourceFormat;
    private final int targetFormat;
    private final int targetMinorFormat;
    private final String targetVersion;
    private final String output;
    private final int inputFiles;
    private final List<String> changes = new ArrayList<>();
    private final Set<String> warnings = new LinkedHashSet<>();

    ConversionReport(int sourceFormat, Versions.Profile target, Path destination, int inputFiles) {
        this.sourceFormat = sourceFormat;
        targetFormat = target.major();
        targetMinorFormat = target.minor();
        targetVersion = target.id();
        output = destination.toString();
        this.inputFiles = inputFiles;
    }

    void changed(String message) {
        changes.add(message);
    }

    void warn(String message) {
        warnings.add(message);
    }

    public String output() {
        return output;
    }

    public int warningCount() {
        return warnings.size();
    }

    public List<String> lines() {
        List<String> result = new ArrayList<>();
        result.add("资源包格式 %d → %d.%d（%s）".formatted(sourceFormat, targetFormat, targetMinorFormat, targetVersion));
        changes.forEach(change -> result.add("  " + change));
        warnings.forEach(warning -> result.add("  注意：" + warning));
        result.add("输出：" + output);
        return List.copyOf(result);
    }

    public String toJson() {
        return PackJson.pretty(this);
    }
}
