package dev.somgester.sylph;

import java.net.URI;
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

    private Provider activeProvider;

    Provider activeProvider() {
        return activeProvider;
    }

    Entry current(Provider provider) {
        return entries.get(provider);
    }

    void set(Provider provider, String key, String model) {
        set(provider, key, model, "");
    }

    void set(Provider provider, String key, String model, String baseUrl) {
        String gateway = provider == Provider.BIFROST && !baseUrl.isBlank() ? bifrostBaseUrl(baseUrl) : null;
        entries.put(provider, new Entry(provider, key.strip(), model.strip(), gateway));
        activeProvider = provider;
    }

    private static String bifrostBaseUrl(String value) {
        try {
            URI uri = URI.create(value.strip());
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getPort() != 0
                    && uri.getPort() <= 65535 && !uri.getRawAuthority().endsWith(":")
                    && !uri.getRawPath().startsWith("//") && uri.toASCIIString().length() <= 2048) {
                return uri.toASCIIString();
            }
        } catch (IllegalArgumentException invalid) {
            // Use the same message without any text from the URL.
        }
        throw new IllegalArgumentException("Enter an HTTPS base URL without credentials, query or fragment.");
    }

    void clear(Provider provider) {
        entries.remove(provider);
        if (activeProvider == provider) {
            activeProvider = null;
        }
    }

    void clear() {
        entries.clear();
        activeProvider = null;
    }

    static final class Entry {

        private final Provider provider;

        private final String key;

        private final String model;

        private final String baseUrl;

        private Entry(Provider provider, String key, String model, String baseUrl) {
            boolean validModel = provider == Provider.BIFROST
                    ? model.length() <= 128 && BIFROST_MODEL_ID.matcher(model).matches()
                    : MODEL_ID.matcher(model).matches();
            if (!key.matches("[!-~]{1,512}") || !validModel) {
                throw new IllegalArgumentException("Enter an API key and a valid model ID.");
            }
            this.provider = provider;
            this.key = key;
            this.model = model;
            this.baseUrl = baseUrl;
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

        String baseUrl() {
            return baseUrl;
        }
    }
}
