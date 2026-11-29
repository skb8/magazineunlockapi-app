package io.github.skb8.mosaic;

import android.annotation.TargetApi;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;

final class WallpaperDownload {
    record FileInfo(String name, String mime) {}

    static FileInfo info(MagazineApi.Photo photo) {
        String path = URI.create(photo.full()).getPath().toLowerCase(Locale.ROOT);
        String extension = path.substring(path.lastIndexOf('.') + 1);
        String mime = switch (extension) {
            case "jpeg", "jpg" -> "image/jpeg";
            case "png" -> "image/png";
            case "avif" -> "image/avif";
            default -> "image/webp";
        };
        String name = photo.id().replaceAll("[^a-zA-Z0-9_-]", "_");
        if (name.length() > 48) name = name.substring(0, 48);
        return new FileInfo("wallpaper-" + name + "." + extension, mime);
    }

    @TargetApi(29)
    static void toGallery(ContentResolver resolver, FileInfo file, byte[] bytes) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, file.name());
        values.put(MediaStore.Images.Media.MIME_TYPE, file.mime());
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Wallpaper Journal");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Could not create gallery entry");
        boolean saved = false;
        try {
            write(resolver, uri, bytes);
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            saved = resolver.update(uri, values, null, null) == 1;
            if (!saved) throw new IOException("Could not publish photo");
        } finally {
            if (!saved) resolver.delete(uri, null, null);
        }
    }

    static void write(ContentResolver resolver, Uri uri, byte[] bytes) throws IOException {
        try (var output = resolver.openOutputStream(uri, "w")) {
            if (output == null) throw new IOException("Could not open photo destination");
            output.write(bytes);
        }
    }
}
