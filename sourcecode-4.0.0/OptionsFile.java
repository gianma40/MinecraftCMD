import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lettura/scrittura delle liste (["a","b"]) di options.txt, lasciando intatto il resto del file. */
public final class OptionsFile {
    private OptionsFile() { }

    public static List<String> getList(File options, String key) {
        List<String> items = new ArrayList<>();
        try {
            if (!options.isFile()) return items;
            for (String line : Files.readAllLines(options.toPath(), StandardCharsets.UTF_8)) {
                if (line.startsWith(key + ":")) {
                    Matcher m = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(line.substring(key.length() + 1));
                    while (m.find()) items.add(m.group(1));
                    break;
                }
            }
        } catch (IOException ignored) {
        }
        return items;
    }

    public static void setList(File options, String key, List<String> items) throws IOException {
        List<String> lines = options.isFile()
                ? new ArrayList<>(Files.readAllLines(options.toPath(), StandardCharsets.UTF_8))
                : new ArrayList<String>();
        StringBuilder sb = new StringBuilder(key + ":[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(items.get(i)).append('"');
        }
        String newLine = sb.append(']').toString();
        boolean replaced = false;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(key + ":")) {
                lines.set(i, newLine);
                replaced = true;
                break;
            }
        }
        if (!replaced) lines.add(newLine);
        Files.write(options.toPath(), lines, StandardCharsets.UTF_8);
    }
}
