package dev.somgester.sylph;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Stores restore references only; conversation contents remain in the agent's own storage. */
final class HerdrSessionStore {

    enum Agent {
        KIRO("kiro", "--resume-id"), CODEX("codex", "resume"), CLAUDE("claude", "--resume");

        final String kind;

        final String resumeArgument;

        Agent(String kind, String resumeArgument) {
            this.kind = kind;
            this.resumeArgument = resumeArgument;
        }
    }

    record Chat(String sessionId, Path directory, Agent agent) {
        Chat(String sessionId, Path directory) {
            this(sessionId, directory, Agent.KIRO);
        }

        Chat {
            Objects.requireNonNull(agent);
            if (sessionId == null || !sessionId.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,255}")
                    || !directory.isAbsolute()) {
                throw new IllegalArgumentException("Invalid saved agent chat");
            }
        }
    }

    static void validatePane(String pane) {
        if (!pane.matches("w[0-9]{1,12}:p[0-9]{1,12}")) {
            throw new IllegalArgumentException("Invalid Herdr pane ID");
        }
    }

    record Tab(String herdrSessionId, String kiroSessionId, Path directory,
            boolean inEditor, HerdrCliTheme theme, Map<String, Chat> paneSessions) {
        Tab(String herdrSessionId, String kiroSessionId, Path directory, boolean inEditor, HerdrCliTheme theme) {
            this(herdrSessionId, kiroSessionId, directory, inEditor, theme, Map.of());
        }

        Tab captured(String pane, Chat chat) {
            var chats = new HashMap<>(paneSessions);
            if (pane != null) {
                chats.put(pane, chat);
            }
            String legacy = chat.agent() == Agent.KIRO ? chat.sessionId() : kiroSessionId;
            return new Tab(herdrSessionId, legacy, directory, inEditor, theme, chats);
        }

        Tab {
            paneSessions = Map.copyOf(paneSessions);
            paneSessions.keySet().forEach(HerdrSessionStore::validatePane);
            if (herdrSessionId == null || !herdrSessionId.matches("sylph-[a-z0-9][a-z0-9_-]{0,57}")) {
                throw new IllegalArgumentException("Invalid Sylph Herdr session identifier");
            }
            if (kiroSessionId != null && !kiroSessionId.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,255}")) {
                throw new IllegalArgumentException("Invalid Kiro session identifier");
            }
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(theme, "theme");
            if (!directory.isAbsolute()) {
                throw new IllegalArgumentException("Session directory must be absolute");
            }
            directory = directory.normalize();
        }
    }

    record State(List<Tab> tabs, String activeSessionId, List<Tab> recentlyClosed) {
        State(List<Tab> tabs, String activeSessionId) {
            this(tabs, activeSessionId, List.of());
        }

        State {
            tabs = List.copyOf(tabs);
            recentlyClosed = List.copyOf(recentlyClosed);
            if (tabs.size() > 100 || recentlyClosed.size() > 20) {
                throw new IllegalArgumentException("Too many saved Herdr tabs");
            }
            Set<String> ids = new HashSet<>();
            for (Tab tab : tabs) {
                if (!ids.add(tab.herdrSessionId())) {
                    throw new IllegalArgumentException("Duplicate Herdr session identifier");
                }
            }
            if (activeSessionId != null && !ids.contains(activeSessionId)) {
                throw new IllegalArgumentException("Active session must refer to a saved tab");
            }
        }

        List<Tab> forDirectory(Path directory) {
            Path folder = directory.toAbsolutePath().normalize();
            return tabs.stream().filter(tab -> sameDirectory(tab.directory(), folder))
                    .sorted(java.util.Comparator.comparing(tab -> tab.herdrSessionId().equals(activeSessionId)))
                    .toList();
        }

        List<Tab> reopenForDirectory(Path directory) {
            Path folder = directory.toAbsolutePath().normalize();
            var closed = recentlyClosed.stream().filter(tab -> sameDirectory(tab.directory(), folder)).findFirst();
            return java.util.stream.Stream.concat(closed.stream(), forDirectory(folder).stream()).toList();
        }

        static State empty() {
            return new State(List.of(), null);
        }
    }

    static boolean sameDirectory(Path first, Path second) {
        if (first.equals(second)) {
            return true;
        }
        try {
            return Files.isSameFile(first, second);
        } catch (IOException | SecurityException unavailable) {
            return false;
        }
    }

    private static final int MAX_BYTES = 1024 * 1024;

    private final Path file;

    HerdrSessionStore(Path file) {
        this.file = file.toAbsolutePath().normalize();
    }

    static String newSessionId() {
        // Keep the full UUID, but encode it compactly: Herdr puts this name in Unix socket paths.
        String uuid = UUID.randomUUID().toString().replace("-", "");
        return "sylph-" + new BigInteger(uuid, 16).toString(36);
    }

    synchronized State load() throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            Path legacy = file.resolveSibling("herdr-sessions.json");
            if (file.getFileName().toString().equals("last-session.json")
                    && Files.exists(legacy, LinkOption.NOFOLLOW_LINKS)) {
                return new HerdrSessionStore(legacy).load();
            }
            return State.empty();
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Herdr session state must be a regular file.");
        }
        byte[] bytes;
        try (var input = Files.newInputStream(file)) {
            bytes = input.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) {
            throw new IOException("Herdr session state exceeds the size limit.");
        }
        try {
            JsonObject root = JsonParser.parseString(StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(bytes)).toString()).getAsJsonObject();
            JsonElement version = root.get("version");
            if (!version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()
                    || !Set.of("1", "2", "3").contains(version.getAsString())) {
                throw new IllegalArgumentException("Unsupported session-state version");
            }
            int schema = version.getAsInt();
            requireFields(root, schema == 3 ? Set.of("version", "tabs", "activeSessionId", "recentlyClosed")
                    : Set.of("version", "tabs", "activeSessionId"));
            var tabs = readTabs(root.getAsJsonArray("tabs"), schema, 100);
            var closed = schema == 3 ? readTabs(root.getAsJsonArray("recentlyClosed"), schema, 20) : List.<Tab>of();
            return new State(tabs, nullableString(root.get("activeSessionId")), closed);
        } catch (RuntimeException malformed) {
            throw new IOException("Cannot read Herdr session state; original file was kept.", malformed);
        }
    }

    private static List<Tab> readTabs(JsonArray tabs, int version, int limit) {
        if (tabs.size() > limit) {
            throw new IllegalArgumentException("Too many saved Herdr tabs");
        }
        var loaded = new java.util.ArrayList<Tab>();
        for (JsonElement element : tabs) {
            JsonObject tab = element.getAsJsonObject();
            var fields = new HashSet<>(Set.of("herdrSessionId", "kiroSessionId", "directory", "inEditor", "theme"));
            var chats = new HashMap<String, Chat>();
            if (version >= 2) {
                fields.add("paneSessions");
                tab.getAsJsonObject("paneSessions").entrySet().forEach(entry -> {
                    var chat = entry.getValue().getAsJsonObject();
                    boolean typed = chat.has("agent");
                    requireFields(chat, typed ? Set.of("sessionId", "directory", "agent")
                            : Set.of("sessionId", "directory"));
                    Agent agent = typed ? Agent.valueOf(string(chat.get("agent"))) : Agent.KIRO;
                    chats.put(entry.getKey(), new Chat(string(chat.get("sessionId")),
                            Path.of(string(chat.get("directory"))), agent));
                });
            }
            requireFields(tab, fields);
            JsonElement inEditor = tab.get("inEditor");
            if (!inEditor.isJsonPrimitive() || !inEditor.getAsJsonPrimitive().isBoolean()) {
                throw new IllegalArgumentException("Expected placement flag");
            }
            loaded.add(new Tab(string(tab.get("herdrSessionId")), nullableString(tab.get("kiroSessionId")),
                    Path.of(string(tab.get("directory"))), inEditor.getAsBoolean(),
                    HerdrCliTheme.valueOf(string(tab.get("theme"))), chats));
        }
        return loaded;
    }

    State update(java.util.function.UnaryOperator<State> change) throws IOException {
        Path lockFile = file.resolveSibling(file.getFileName() + ".lock");
        Files.createDirectories(file.getParent());
        // Serialize trackers in the same JVM before taking the cross-process lock.
        synchronized (HerdrSessionStore.class) {
            try (var channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    var lock = channel.lock()) {
                if (!lock.isValid()) {
                    throw new IOException("Could not lock Herdr session state.");
                }
                State previous = load();
                State next = change.apply(previous);
                if (!next.equals(previous)) {
                    save(next);
                }
                return next;
            }
        }
    }

    synchronized void save(State state) throws IOException {
        Objects.requireNonNull(state, "state");
        // Never replace an invalid or newer-format file with a blank/default state.
        load();
        JsonObject root = new JsonObject();
        root.addProperty("version", 3);
        root.add("tabs", writeTabs(state.tabs()));
        root.add("recentlyClosed", writeTabs(state.recentlyClosed()));
        root.add("activeSessionId", jsonString(state.activeSessionId()));
        byte[] bytes = (root + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            throw new IOException("Herdr session state exceeds the size limit.");
        }
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), ".herdr-sessions-", ".tmp");
        try {
            if (Files.getFileAttributeView(temporary, PosixFileAttributeView.class) != null) {
                Files.setPosixFilePermissions(temporary, PosixFilePermissions.fromString("rw-------"));
            }
            try (FileChannel output = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    output.write(buffer);
                }
                output.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            if (Files.getFileAttributeView(file, PosixFileAttributeView.class) != null) {
                try (FileChannel directory = FileChannel.open(file.getParent(), StandardOpenOption.READ)) {
                    directory.force(true);
                }
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static JsonArray writeTabs(List<Tab> savedTabs) {
        JsonArray tabs = new JsonArray();
        for (Tab saved : savedTabs) {
            JsonObject tab = new JsonObject();
            tab.addProperty("herdrSessionId", saved.herdrSessionId());
            tab.add("kiroSessionId", jsonString(saved.kiroSessionId()));
            tab.addProperty("directory", saved.directory().toString());
            tab.addProperty("inEditor", saved.inEditor());
            tab.addProperty("theme", saved.theme().name());
            var chats = new JsonObject();
            saved.paneSessions().forEach((pane, chat) -> {
                var record = new JsonObject();
                record.addProperty("sessionId", chat.sessionId());
                record.addProperty("directory", chat.directory().toString());
                if (chat.agent() != Agent.KIRO) {
                    record.addProperty("agent", chat.agent().name());
                }
                chats.add(pane, record);
            });
            tab.add("paneSessions", chats);
            tabs.add(tab);
        }
        return tabs;
    }

    private static void requireFields(JsonObject object, Set<String> fields) {
        if (!object.keySet().equals(fields)) {
            throw new IllegalArgumentException("Unexpected session-state fields");
        }
    }

    private static String string(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a session-state string");
        }
        return value.getAsString();
    }

    private static String nullableString(JsonElement value) {
        return value != null && value.isJsonNull() ? null : string(value);
    }

    private static JsonElement jsonString(String value) {
        return value == null ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(value);
    }
}
