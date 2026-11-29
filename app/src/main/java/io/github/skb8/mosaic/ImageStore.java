package io.github.skb8.mosaic;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

final class ImageStore {
    private static final int IMAGE_LIMIT = 16 * 1024 * 1024;
    private static final long DISK_LIMIT = 120L * 1024 * 1024;
    private static final Object DISK_LOCK = new Object();
    private static final ConcurrentHashMap<String, FutureTask<byte[]>> PENDING = new ConcurrentHashMap<>();
    private final File directory;

    ImageStore(Context context) { directory = new File(context.getCacheDir(), "wallpapers"); }

    boolean contains(String url) { return file(url).isFile(); }

    byte[] bytes(String url) throws IOException {
        if (url.isEmpty() || !url.equals(MagazineApi.imageUrl(url))) throw new IOException("Invalid image URL");
        File file = file(url);
        byte[] cached = read(file);
        if (cached != null) return cached;
        var task = new FutureTask<>(() -> {
            byte[] existing = read(file);
            if (existing != null) return existing;
            byte[] data = download(url);
            write(file, data);
            return data;
        });
        var running = PENDING.putIfAbsent(url, task);
        if (running != null) return await(running);
        try {
            task.run();
            return await(task);
        } finally {
            PENDING.remove(url, task);
        }
    }

    private File file(String url) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (byte b : digest) {
                name.append(Character.forDigit((b >> 4) & 15, 16));
                name.append(Character.forDigit(b & 15, 16));
            }
            return new File(directory, name + ".img");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static byte[] await(FutureTask<byte[]> task) throws IOException {
        try {
            return task.get();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("Image download interrupted", error);
        } catch (ExecutionException error) {
            throw new IOException("Image request failed", error.getCause());
        }
    }

    private static byte[] read(File file) {
        try (var input = new FileInputStream(file)) {
            byte[] data = MagazineApi.read(input, IMAGE_LIMIT);
            if (data.length == 0) return null;
            file.setLastModified(System.currentTimeMillis());
            return data;
        } catch (IOException ignored) {
            return null;
        }
    }

    private void write(File destination, byte[] data) {
        synchronized (DISK_LOCK) {
            if (!directory.isDirectory() && !directory.mkdirs()) return;
            File temporary = null;
            try {
                temporary = File.createTempFile("pending-", ".tmp", directory);
                try (var output = new FileOutputStream(temporary)) {
                    output.write(data);
                }
                if (temporary.renameTo(destination)) prune();
            } catch (IOException ignored) {
                // The foreground request can still use the downloaded bytes.
            } finally {
                if (temporary != null) temporary.delete();
            }
        }
    }

    private void prune() {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".img"));
        if (files == null) return;
        long size = 0;
        for (File file : files) size += file.length();
        if (size <= DISK_LIMIT) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File file : files) {
            long length = file.length();
            if (file.delete()) size -= length;
            if (size <= DISK_LIMIT) return;
        }
    }

    private static byte[] download(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(12_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "image/webp,image/*");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("Image HTTP error");
            String type = connection.getContentType();
            if (type != null && !type.startsWith("image/")) throw new IOException("Invalid image response");
            try (var body = connection.getInputStream()) {
                byte[] data = MagazineApi.read(body, IMAGE_LIMIT);
                if (data.length == 0) throw new IOException("Empty image");
                return data;
            }
        } finally {
            connection.disconnect();
        }
    }
}
