package io.github.muzachio.moneytrail.personal.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The known names are written three times: here, for the files the backend writes (the CSV export,
 * #146); in the app's translations, which show them; and in V12, which matched the names people had
 * typed before. A name changed in one place only would make the export say something else than the
 * app.
 */
class KnownNameTranslationsTests {

    private static final Path LOCALES = Path.of("../frontend/src/i18n/locales");
    // ('food', 'EXPENSE', 'Food', 'Alimentação')
    private static final Pattern V12_NAME =
            Pattern.compile("\\('([a-z-]+)', '(EXPENSE|INCOME)', '([^']+)', '([^']+)'\\)");

    @Test
    void theEnglishNamesAreTheAppsEnglishTranslations() throws IOException {
        assertThat(translations("en.json")).containsExactlyEntriesOf(namesBy(KnownName::english));
    }

    @Test
    void thePortugueseNamesAreTheAppsPortugueseTranslations() throws IOException {
        assertThat(translations("pt-PT.json")).containsExactlyEntriesOf(namesBy(KnownName::portuguese));
    }

    @Test
    void theNamesAreV12s() throws IOException {
        Map<String, String> v12 = new LinkedHashMap<>();
        Matcher name = V12_NAME.matcher(migration("V12__category_keys.sql"));
        while (name.find()) {
            v12.put(name.group(1), name.group(2) + " " + name.group(3) + " " + name.group(4));
        }

        assertThat(v12)
                .containsExactlyEntriesOf(
                        namesBy(known -> known.kind() + " " + known.english() + " " + known.portuguese()));
    }

    private static Map<String, String> namesBy(Function<KnownName, String> name) {
        Map<String, String> names = new LinkedHashMap<>();
        Arrays.stream(KnownName.values()).forEach(known -> names.put(known.key(), name.apply(known)));
        return names;
    }

    /** {@code categories.names} of a translation file, by key, in the file's order. */
    private static Map<String, String> translations(String file) throws IOException {
        Map<String, String> names = JsonPath.read(Files.readString(LOCALES.resolve(file)), "$.categories.names");
        return names;
    }

    private static String migration(String file) throws IOException {
        try (InputStream in = KnownNameTranslationsTests.class.getResourceAsStream("/db/migration/" + file)) {
            return new String(Objects.requireNonNull(in, file).readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
