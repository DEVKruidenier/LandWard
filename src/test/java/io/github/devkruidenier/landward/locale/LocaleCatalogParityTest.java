package io.github.devkruidenier.landward.locale;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ensures every bundled language has every player-visible LandWard message. */
final class LocaleCatalogParityTest {

    private static final List<String> LOCALES = LocaleCatalog.LOCALES;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[A-Za-z0-9_-]+}");

    @Test
    void everyBundledCatalogMatchesEnglishKeysAndPlaceholders() throws Exception {
        Map<String, String> english = messages("en_US");
        for (String locale : LOCALES) {
            Map<String, String> translated = messages(locale);
            assertEquals(english.keySet(), translated.keySet(),
                    "Language catalog keys must exactly match English: " + locale);
            english.forEach((key, text) -> assertEquals(placeholders(text), placeholders(translated.get(key)),
                    "Placeholder mismatch: " + locale + " " + key));
        }
    }

    private static List<String> placeholders(String text) {
        return PLACEHOLDER.matcher(text).results().map(match -> match.group()).sorted().toList();
    }

    private Map<String, String> messages(String locale) throws Exception {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        var yaml = new Yaml(new SafeConstructor(options));
        InputStream resource = getClass().getClassLoader().getResourceAsStream("lang/" + locale + ".yml");
        if (resource == null) throw new IllegalStateException("Missing bundled language: " + locale);
        Map<String, String> result = new HashMap<>();
        try (var reader = new InputStreamReader(resource, StandardCharsets.UTF_8)) {
            Object parsed = yaml.load(reader);
            assertTrue(parsed instanceof Map<?, ?>, "Language catalog is not a mapping: " + locale);
            collect((Map<?, ?>) parsed, "", result);
        }
        return result;
    }

    private static void collect(Map<?, ?> section, String prefix, Map<String, String> result) {
        section.forEach((key, value) -> {
            String path = prefix + key;
            if (value instanceof Map<?, ?> mapping) {
                collect(mapping, path + ".", result);
            } else {
                assertTrue(value instanceof String, "Non-text translation value: " + path);
                result.put(path, (String) value);
            }
        });
    }
}
