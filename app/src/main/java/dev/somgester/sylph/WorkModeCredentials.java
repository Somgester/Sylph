package dev.somgester.sylph;

import java.util.EnumMap;
import java.util.Locale;
import java.util.regex.Pattern;

/** Credentials for the current desktop session. Accessed on the JavaFX thread. */
final class WorkModeCredentials {

    private static final Pattern MODEL_ID = Pattern.compile("(?:models/)?[A-Za-z0-9._:-]{1,128}");

    private static final Pattern BIFROST_MODEL_ID = Pattern.compile("[A-Za-z0-9._:-]+(?:/[A-Za-z0-9._:-]+)*");

    enum Provider {
        OPENAI("OpenAI"), GEMINI("Gemini"), CLAUDE("Claude"), BIFROST("Bifrost Gateway");

        private final String label;

        Provider(String label) {
            this.label = label;
        }

        String route() {
            return "/work/" + name().toLowerCase(Locale.ROOT);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private final EnumMap<Provider, Entry> entries = new EnumMap<>(Provider.class);

    Entry current(Provider provider) {
        return entries.get(provider);
    }

    void set(Provider provider, String key, String model) {
        entries.put(provider, new Entry(provider, key.strip(), model.strip()));
    }

    void clear(Provider provider) {
        entries.remove(provider);
    }

    void clear() {
        entries.clear();
    }

    static final class Entry {

        private final Provider provider;

        private final String key;

        private final String model;

        private Entry(Provider provider, String key, String model) {
            boolean validModel = provider == Provider.BIFROST
                    ? model.length() <= 128 && BIFROST_MODEL_ID.matcher(model).matches()
                    : MODEL_ID.matcher(model).matches();
            if (!key.matches("[!-~]{1,512}") || !validModel) {
                throw new IllegalArgumentException("Enter an API key and a valid model ID.");
            }
            this.provider = provider;
            this.key = key;
            this.model = model;
        }

        Provider provider() {
            return provider;
        }

        String key() {
            return key;
        }

        String model() {
            return model;
        }
    }
}
