package pl.lokos.core.maintenance;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.logging.Level;

/**
 * Keeps the server's other plugins up to date from Modrinth (plugins/Core/plugin-updates.json): a newer release for
 * Paper is downloaded, its SHA-512 checked against Modrinth, and saved to the plugins/update folder under the same
 * file name, which Paper swaps in on the next restart. A running plugin is never replaced and nothing is
 * downgraded. Also blocks the client versions ViaVersion warns about (below the resource pack's 1.21.6).
 */
public final class PluginUpdater {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final List<String> VIA_BLOCKED = List.of("1.20.5-1.20.6", "1.21-1.21.1", "1.21.2-1.21.3", "1.21.4");

    /** plugin-updates.json */
    public static final class Settings {
        boolean enabled = true;
        int intervalHours = 6;
        /** Plugin name as in plugin.yml → Modrinth project slug. */
        Map<String, String> plugins = new LinkedHashMap<>(Map.of("ViaVersion", "viaversion", "ViaBackwards", "viabackwards"));
        boolean blockUnsafeViaVersions = true;
    }

    private final JavaPlugin plugin;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private Settings settings = new Settings();

    public PluginUpdater(JavaPlugin plugin) { this.plugin = Objects.requireNonNull(plugin); }

    public void start() {
        try { settings = load(); } catch (IOException | RuntimeException error) {
            plugin.getLogger().log(Level.WARNING, "Aktualizacje pluginów: nie odczytano plugin-updates.json, używam domyślnych.", error);
        }
        if (settings.blockUnsafeViaVersions) blockViaVersions();
        if (!settings.enabled) return;
        long period = Math.max(1, settings.intervalHours) * 3600L * 20L;
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::checkAll, 20L * 60L, period);
    }

    private Settings load() throws IOException {
        Path file = plugin.getDataFolder().toPath().resolve("plugin-updates.json");
        if (!Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(new Settings()), StandardCharsets.UTF_8);
            return new Settings();
        }
        Settings read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Settings.class);
        return read == null ? new Settings() : read;
    }

    /** Adds the versions from ViaVersion's own warning to its block-versions (applies after the next restart). */
    private void blockViaVersions() {
        Path config = plugin.getDataFolder().toPath().getParent().resolve("ViaVersion/config.yml");
        if (!Files.isRegularFile(config)) return;
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(config.toFile());
            List<String> blocked = new ArrayList<>(yaml.getStringList("block-versions"));
            boolean changed = false;
            for (String range : VIA_BLOCKED) if (!blocked.contains(range)) { blocked.add(range); changed = true; }
            if (!changed) return;
            yaml.set("block-versions", blocked);
            yaml.save(config.toFile());
            plugin.getLogger().warning("ViaVersion: zablokowano niebezpieczne wersje klienta " + VIA_BLOCKED
                    + " (block-versions). Zadziała po restarcie serwera.");
        } catch (IOException | RuntimeException error) {
            plugin.getLogger().log(Level.WARNING, "ViaVersion: nie zapisano block-versions.", error);
        }
    }

    private void checkAll() {
        for (var entry : settings.plugins.entrySet()) {
            try { check(entry.getKey(), entry.getValue()); }
            catch (IOException | InterruptedException | RuntimeException error) {
                plugin.getLogger().log(Level.WARNING, "Aktualizacje: nie sprawdzono " + entry.getKey() + ": " + error.getMessage());
                if (error instanceof InterruptedException) { Thread.currentThread().interrupt(); return; }
            }
        }
    }

    private void check(String name, String slug) throws IOException, InterruptedException {
        Plugin installed = Bukkit.getPluginManager().getPlugin(name);
        if (installed == null || slug == null || !slug.matches("[a-zA-Z0-9_-]{2,64}")) return;
        String current = installed.getPluginMeta().getVersion();
        Path jar = jarOf(installed);
        if (jar == null) return;
        String query = "loaders=" + URLEncoder.encode("[\"paper\"]", StandardCharsets.UTF_8)
                + "&game_versions=" + URLEncoder.encode("[\"" + Bukkit.getMinecraftVersion() + "\"]", StandardCharsets.UTF_8);
        JsonArray versions = getJson("https://api.modrinth.com/v2/project/" + slug + "/version?" + query).getAsJsonArray();
        JsonObject latest = null;
        for (JsonElement element : versions) {
            JsonObject version = element.getAsJsonObject();
            if ("release".equals(version.get("version_type").getAsString())) { latest = version; break; }
        }
        if (latest == null) return;
        String remote = latest.get("version_number").getAsString();
        if (compare(remote, current) <= 0) return;
        JsonObject file = null;
        for (JsonElement element : latest.getAsJsonArray("files")) {
            JsonObject candidate = element.getAsJsonObject();
            if (file == null || candidate.get("primary").getAsBoolean()) file = candidate;
        }
        if (file == null) return;
        String url = file.get("url").getAsString();
        String sha512 = file.getAsJsonObject("hashes").get("sha512").getAsString();
        if (!url.startsWith("https://cdn.modrinth.com/")) throw new IOException("nieoczekiwany adres pobierania");
        Path updateDir = Bukkit.getUpdateFolderFile().toPath();
        Path target = updateDir.resolve(jar.getFileName().toString());
        if (Files.isRegularFile(target) && sha512.equalsIgnoreCase(hash(Files.readAllBytes(target)))) return;
        HttpResponse<byte[]> download = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(2))
                .header("User-Agent", "RawCraft-Core/" + plugin.getPluginMeta().getVersion()).build(), HttpResponse.BodyHandlers.ofByteArray());
        if (download.statusCode() != 200) throw new IOException("HTTP " + download.statusCode());
        byte[] bytes = download.body();
        if (!sha512.equalsIgnoreCase(hash(bytes))) throw new IOException("suma SHA-512 się nie zgadza, plik odrzucony");
        Files.createDirectories(updateDir);
        Path temp = Files.createTempFile(updateDir, "core-update", ".tmp");
        Files.write(temp, bytes);
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        plugin.getLogger().warning("Aktualizacje: " + name + " " + current + " → " + remote
                + " pobrany do " + updateDir.getFileName() + "/" + target.getFileName() + ". Zostanie podmieniony przy restarcie.");
    }

    private JsonElement getJson(String url) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("User-Agent", "RawCraft-Core/" + plugin.getPluginMeta().getVersion()).build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("Modrinth HTTP " + response.statusCode());
        return JsonParser.parseString(response.body());
    }

    private static Path jarOf(Plugin plugin) {
        try {
            var source = plugin.getClass().getProtectionDomain().getCodeSource();
            if (source == null) return null;
            Path path = Path.of(source.getLocation().toURI());
            return path.toString().endsWith(".jar") ? path : null;
        } catch (Exception unknown) { return null; }
    }

    private static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    /** Numeric comparison of "5.5.1" style versions; anything after the numbers (-SNAPSHOT, +build) is ignored. */
    static int compare(String a, String b) {
        int[] x = numbers(a), y = numbers(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int left = i < x.length ? x[i] : 0, right = i < y.length ? y[i] : 0;
            if (left != right) return Integer.compare(left, right);
        }
        return 0;
    }

    private static int[] numbers(String version) {
        String core = version == null ? "" : version.strip().replaceFirst("^[vV]", "").split("[-+ ]", 2)[0];
        return Arrays.stream(core.split("\\.")).filter(part -> part.matches("\\d{1,9}")).mapToInt(Integer::parseInt).toArray();
    }
}
