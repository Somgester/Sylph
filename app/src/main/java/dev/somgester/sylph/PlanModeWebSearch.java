package dev.somgester.sylph;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class PlanModeWebSearch {

    private static final URI WIKIPEDIA = URI.create("https://en.wikipedia.org/w/rest.php/v1/search/page");

    private static final int LIMIT = 8;

    private static final int MAX_RESPONSE_BYTES = 262_144;

    record Result(String title, URI uri) {
        @Override
        public String toString() {
            return title;
        }
    }

    private record Page(long id, String title) { }

    private record Response(List<Page> pages) { }

    private final URI endpoint;

    PlanModeWebSearch() {
        this(WIKIPEDIA);
    }

    PlanModeWebSearch(URI endpoint) {
        this.endpoint = endpoint;
    }

    List<Result> search(String query) throws IOException {
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
        URI request = URI.create(endpoint + "?limit=" + LIMIT + "&q=" + encoded);
        var connection = (HttpURLConnection) request.toURL().openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "Sylph/1.0 (https://github.com/Somgester/Sylph)");
        try {
            int status = connection.getResponseCode();
            if (status != 200) {
                throw new IOException("Wikipedia returned HTTP " + status + ".");
            }
            try (var body = connection.getInputStream()) {
                byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new IOException("Wikipedia returned too much data.");
                }
                return parse(new String(bytes, StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static List<Result> parse(String json) throws IOException {
        Response response;
        try {
            response = new Gson().fromJson(json, Response.class);
        } catch (JsonParseException invalid) {
            throw new IOException("Wikipedia returned invalid search data.", invalid);
        }
        if (response == null || response.pages() == null) {
            throw new IOException("Wikipedia returned invalid search data.");
        }
        List<Result> results = new ArrayList<>();
        for (Page page : response.pages()) {
            if (page != null && page.id() > 0 && page.title() != null && !page.title().isBlank()) {
                results.add(new Result(page.title(), URI.create("https://en.wikipedia.org/?curid=" + page.id())));
                if (results.size() == LIMIT) {
                    break;
                }
            }
        }
        return List.copyOf(results);
    }
}
