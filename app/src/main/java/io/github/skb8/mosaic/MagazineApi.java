package io.github.skb8.mosaic;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class MagazineApi {
    static final int FEATURED = -1;
    private static final String BASE = "https://magazineunlock.vivo.com.cn/balance/magazine/";
    private static final String IMAGE_HOST = "magazineunlockstatic.vivo.com.cn";
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;

    record Category(int id, String name) {}
    record Collection(String id, String title, String description, String cover, int count) {}
    record Photo(String id, String title, String preview, String full) {}
    record Page(List<Collection> items, boolean more) {}

    List<Category> categories() throws IOException, JSONException {
        JSONArray entries = result(post("collection/queryCategory.do", new JSONObject()));
        Map<Integer, Category> categories = new LinkedHashMap<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject item = entries.optJSONObject(i);
            if (item == null || !item.has("id")) continue;
            int id = item.optInt("id", Integer.MIN_VALUE);
            if (id == Integer.MIN_VALUE) continue;
            String name = value(item, "name");
            if (!name.isEmpty()) categories.putIfAbsent(id, new Category(id, name));
        }
        return new ArrayList<>(categories.values());
    }

    Page collections(int category, int page) throws IOException, JSONException {
        JSONObject body = new JSONObject();
        String path = "collection/querySelectCollection.do";
        if (category == FEATURED) {
            body.put("pageNo", String.valueOf(page));
        } else {
            path = "collection/queryCollectionByCategory.do";
            body.put("categoryId", String.valueOf(category));
            body.put("pageNo", page);
        }
        JSONObject response = post(path, body);
        JSONArray data = result(response);
        List<Collection> items = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String id = value(item, "id");
            if (id.isEmpty()) continue;
            String cover = imageUrl(value(item, "coverUrl"));
            if (cover.isEmpty()) {
                JSONArray images = item.optJSONArray("showImgs");
                JSONObject first = images == null ? null : images.optJSONObject(0);
                if (first != null) cover = imageUrl(value(first, "thumbVivo"));
            }
            items.add(new Collection(id, value(item, "name"), value(item, "content"),
                    cover, item.optInt("collectionImgNum", 0)));
        }
        return new Page(items, data.length() > 0 && response.optBoolean("hasNext"));
    }

    List<Photo> photos(String collectionId, String ratio) throws IOException, JSONException {
        JSONObject body = new JSONObject()
                .put("collectionId", collectionId)
                .put("imgScale", ratio)
                .put("sceneType", 2);
        JSONArray data = result(post("collection/queryCollectionImg.do", body));
        Map<String, Photo> photos = new LinkedHashMap<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null || item.optInt("imgType", 1) != 1
                    || !value(item, "videoUrl").isEmpty()) continue;

            String full = imageUrl(value(item, "url_img"));
            String preview = previewUrl(item.optJSONObject("size"));
            if (full.isEmpty()) full = preview;
            if (full.isEmpty()) continue;
            if (preview.isEmpty()) preview = full;
            String id = value(item, "img_id");
            if (id.isEmpty()) id = full;
            photos.putIfAbsent(id, new Photo(id, value(item, "title"), preview, full));
        }
        return new ArrayList<>(photos.values());
    }

    private static String previewUrl(JSONObject sizes) {
        if (sizes == null) return "";
        String best = "";
        long bestArea = Long.MAX_VALUE;
        var names = sizes.keys();
        while (names.hasNext()) {
            String name = names.next();
            String url = imageUrl(value(sizes, name));
            if (url.isEmpty()) continue;
            long area = Long.MAX_VALUE - 1;
            String[] dimensions = name.split("x", 2);
            if (dimensions.length == 2) {
                try {
                    area = (long) Integer.parseInt(dimensions[0]) * Integer.parseInt(dimensions[1]);
                } catch (NumberFormatException ignored) {
                    // A valid still image URL remains usable without a size label.
                }
            }
            if (area < bestArea) {
                best = url;
                bestArea = area;
            }
        }
        return best;
    }

    private static String value(JSONObject item, String name) {
        return item.isNull(name) ? "" : item.optString(name, "").trim();
    }

    private static JSONArray result(JSONObject response) throws IOException {
        JSONArray data = response.optJSONArray("data");
        if (data == null) throw new IOException("Magazine response is missing its data array");
        return data;
    }

    private static JSONObject post(String path, JSONObject body) throws IOException, JSONException {
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        try {
            conn.setConnectTimeout(8_000);
            conn.setReadTimeout(12_000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setDoOutput(true);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream network = conn.getOutputStream()) {
                network.write(payload);
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
            try (InputStream network = conn.getInputStream()) {
                JSONObject data = new JSONObject(new String(read(network, MAX_RESPONSE_BYTES),
                        StandardCharsets.UTF_8));
                if (data.optInt("stat") != 200) throw new IOException("Magazine status " + data.optInt("stat"));
                return data;
            }
        } finally {
            conn.disconnect();
        }
    }

    static String imageUrl(String raw) {
        if (raw.isEmpty()) return "";
        try {
            URI uri = URI.create(raw);
            if (!IMAGE_HOST.equalsIgnoreCase(uri.getHost()) || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)) return "";
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                return "";
            }
            String path = uri.getPath();
            if (path == null) return "";
            path = path.toLowerCase(Locale.ROOT);
            if (!path.endsWith(".webp") && !path.endsWith(".jpg") && !path.endsWith(".jpeg")
                    && !path.endsWith(".png") && !path.endsWith(".avif")) return "";
            return "https" + raw.substring(raw.indexOf(':'));
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int size;
        while ((size = input.read(buffer)) != -1) {
            if (bytes.size() > limit - size) throw new IOException("Response exceeds size limit");
            bytes.write(buffer, 0, size);
        }
        return bytes.toByteArray();
    }
}
