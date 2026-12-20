package dev.fieldradio;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import net.minecraft.Util;

final class SkinLookup {
    record Skin(String url, boolean slim) {}

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private static final Cache<String, CompletableFuture<Optional<Skin>>> CACHE = CacheBuilder.newBuilder()
            .maximumSize(512).expireAfterWrite(15, TimeUnit.MINUTES).build();

    static CompletableFuture<Optional<Skin>> fetch(String name) {
        if (!name.matches("[A-Za-z0-9_]{1,16}")) return CompletableFuture.completedFuture(Optional.empty());
        try {
            String key = name.toLowerCase(Locale.ROOT);
            var result = CACHE.get(key, () -> CompletableFuture.supplyAsync(
                    () -> mojang(name).or(() -> ely(name)), Util.backgroundExecutor()));
            result.whenComplete((skin, error) -> {
                if (error != null || skin.isEmpty()) CACHE.asMap().remove(key, result);
            });
            return result;
        } catch (ExecutionException error) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
    }

    private static Optional<Skin> ely(String name) {
        return json("https://skinsystem.ely.by/textures/" + name + "?version=2").flatMap(SkinLookup::texture);
    }

    private static Optional<Skin> mojang(String name) {
        return json("https://api.minecraftservices.com/minecraft/profile/lookup/name/" + name)
                .or(() -> json("https://api.mojang.com/users/profiles/minecraft/" + name))
                .filter(object -> object.has("id") && object.get("id").isJsonPrimitive())
                .map(object -> object.get("id").getAsString())
                .map(id -> id.replace("-", ""))
                .filter(id -> id.matches("[A-Fa-f0-9]{32}"))
                .flatMap(id -> json("https://sessionserver.mojang.com/session/minecraft/profile/" + id))
                .flatMap(SkinLookup::decodeProfile);
    }

    static Optional<Skin> decodeProfile(JsonObject profile) {
        if (!profile.has("properties") || !profile.get("properties").isJsonArray()) return Optional.empty();
        for (var entry : profile.getAsJsonArray("properties")) {
            try {
                var property = entry.getAsJsonObject();
                if (!"textures".equals(property.get("name").getAsString())) continue;
                byte[] decoded = Base64.getDecoder().decode(property.get("value").getAsString());
                var textures = JsonParser.parseString(new String(decoded, StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonObject("textures");
                if (textures != null) return texture(textures);
            } catch (RuntimeException ignored) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static Optional<Skin> texture(JsonObject textures) {
        try {
            var skin = textures.getAsJsonObject("SKIN");
            if (skin == null || !skin.has("url")) return Optional.empty();
            var uri = URI.create(skin.get("url").getAsString());
            if (!trustedTexture(uri)) return Optional.empty();
            var metadata = skin.getAsJsonObject("metadata");
            boolean slim = metadata != null && metadata.has("model") && "slim".equals(metadata.get("model").getAsString());
            return Optional.of(new Skin("https://" + uri.getHost() + uri.getRawPath(), slim));
        } catch (RuntimeException ignored) {
            return Optional.empty();
        }
    }

    static boolean trustedTexture(URI uri) {
        if (uri.getHost() == null || uri.getRawPath() == null || uri.getPort() != -1 || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null) return false;
        if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) return false;
        return switch (uri.getHost().toLowerCase(Locale.ROOT)) {
            case "textures.minecraft.net" -> uri.getRawPath().matches("/texture/[a-fA-F0-9]{32,64}");
            case "skinsystem.ely.by", "ely.by", "textures.ely.by" ->
                    uri.getRawPath().matches("/(?:storage/skins/|textures/|minecraft/skins/|skins/|texture/)?[A-Za-z0-9_-]{1,128}(?:\\.png)?");
            default -> false;
        };
    }

    private static Optional<JsonObject> json(String url) {
        try {
            var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6)).GET().build();
            var response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) return Optional.empty();
                byte[] contents = body.readNBytes(32_769);
                if (contents.length > 32_768) return Optional.empty();
                return Optional.of(JsonParser.parseString(new String(contents, StandardCharsets.UTF_8)).getAsJsonObject());
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException ignored) {
            // The other provider or the bot's standard texture can be used when the service is unavailable.
        }
        return Optional.empty();
    }

    private SkinLookup() {}
}
