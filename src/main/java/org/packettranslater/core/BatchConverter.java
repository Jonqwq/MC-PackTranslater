package org.packettranslater.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class BatchConverter {
    public record Item(Path source, ConversionReport report, String error) {
    }

    public record Progress(int completed, int total, String stage) {
    }

    private record Job(int index, Path source, Path output) {
    }

    private record Finished(int index, Item item) {
    }

    private BatchConverter() {
    }

    /**
     * An explicit destination is a shared directory when more than one source is selected.
     */
    public static List<Item> convert(List<Path> sources, Path destination, PackConverter.Options options, int parallelism, Consumer<Progress> progress) {
        if (parallelism < 1) {
            throw new IllegalArgumentException("并行任务数必须大于 0");
        }

        List<Path> directories = new ArrayList<>();

        for (Path source : sources) {
            if (Files.isDirectory(source)) {
                try {
                    directories.add(source.toRealPath());
                } catch (IOException ignored) {
                    // Converting this source below will report its access error.
                }
            }
        }

        Item[] results = new Item[sources.size()];
        List<Job> jobs = new ArrayList<>();
        Set<Path> reserved = new HashSet<>();
        boolean multiple = sources.size() > 1;
        progress.accept(new Progress(0, sources.size(), "准备转换"));
        for (int i = 0; i < sources.size(); i++) {
            Path source = sources.get(i);
            try {
                source.toRealPath();
                Path output = destination;
                if (multiple || output == null) {
                    Path parent = destination == null ? source.toAbsolutePath().normalize().getParent() : destination;
                    Path directory = PackFiles.resolveDirectory(parent == null ? source : parent);
                    output = PackConverter.suggestOutput(source, options.target().id(), options.folder(), directory, reserved);
                }
                output = PackFiles.validateOutput(directories, output);
                reserved.add(output);
                jobs.add(new Job(i, source, output));
            } catch (IOException | RuntimeException e) {
                results[i] = failed(source, e);
            }
        }

        int completed = results.length - jobs.size();
        if (completed > 0) {
            progress.accept(new Progress(completed, results.length, "准备转换"));
        }
        if (jobs.size() == 1) {
            Job job = jobs.get(0);
            results[job.index] = convertOne(job, options, stage -> {
                if (!multiple) {
                    progress.accept(new Progress(0, 1, stage));
                }
            });
            progress.accept(new Progress(results.length, results.length, "转换结束"));
        } else if (!jobs.isEmpty()) {
            runBatch(jobs, results, options, parallelism, progress);
        }
        return List.of(results);
    }

    private static void runBatch(List<Job> jobs, Item[] results, PackConverter.Options options,
                                 int parallelism, Consumer<Progress> progress) {
        var workers = Executors.newFixedThreadPool(Math.min(parallelism, jobs.size()),
                task -> new Thread(task, "resource-pack-worker"));
        var completion = new ExecutorCompletionService<Finished>(workers);
        try {
            for (Job job : jobs) {
                completion.submit(() -> new Finished(job.index, convertOne(job, options, ignored -> {
                })));
            }
            for (int completed = results.length - jobs.size(); completed < results.length; completed++) {
                Finished finished = completion.take().get();
                results[finished.index] = finished.item;
                progress.accept(new Progress(completed + 1, results.length, "正在批量转换"));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("批量转换已中断", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("批量转换任务异常", e.getCause());
        } finally {
            workers.shutdownNow();
        }
    }

    private static Item convertOne(Job job, PackConverter.Options options, Consumer<String> progress) {
        try {
            return new Item(job.source, PackConverter.convert(job.source, job.output, options, progress), null);
        } catch (IOException | RuntimeException e) {
            return failed(job.source, e);
        }
    }

    private static Item failed(Path source, Exception e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return new Item(source, null, message);
    }
}
