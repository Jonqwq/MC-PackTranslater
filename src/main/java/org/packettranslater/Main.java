package org.packettranslater;

import org.packettranslater.cli.CommandLine;
import org.packettranslater.desktop.QtDesktop;

import java.awt.GraphicsEnvironment;
import java.io.Console;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        if (!interactiveConsole()) {
            System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(System.err, true, StandardCharsets.UTF_8));
        }
        int status = args.length == 0 && !GraphicsEnvironment.isHeadless()
                ? QtDesktop.run() : CommandLine.run(args);
        if (status != 0) {
            System.exit(status);
        }
    }

    private static boolean interactiveConsole() {
        Console console = System.console();
        if (console == null) {
            return false;
        }
        try {
            return (boolean) Console.class.getMethod("isTerminal").invoke(console);
        } catch (ReflectiveOperationException e) {
            // On Java 17, a non-null console already indicates a terminal.
            return true;
        }
    }
}
