package com.ktgoesan.ledger;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.XmlResourceParser;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * v2.6.0-g1 — 앱 안에서 내려받은 업데이트 APK 를 설치 화면에 건네주는 작은 ContentProvider.
 *
 * <p>칠금점 2.6.0 래퍼의 KtFileProvider 를 괴산점용으로 옮겼다.
 * {@code res/xml/file_paths.xml} 에 적은 폴더(cache-path · files-path) 안의 파일만 연다.
 * 주소 모양: {@code content://com.ktgoesan.ledger.fileprovider/cache/update/update.apk}</p>
 */
public class KtFileProvider extends ContentProvider {

    public static final String AUTHORITY_SUFFIX = ".fileprovider";
    private static final String SEGMENT_PATTERN = "[A-Za-z0-9._-]{1,80}";

    private Map<String, File> roots;

    @Override
    public boolean onCreate() {
        Context context = getContext();
        if (context != null) {
            roots = readRoots(context);
        }
        return true;
    }

    @Override
    public String getType(Uri uri) {
        List<String> segments = uri == null ? null : uri.getPathSegments();
        String last = (segments == null || segments.isEmpty())
                ? "" : segments.get(segments.size() - 1).toLowerCase(Locale.US);
        if (last.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (last.endsWith(".png")) return "image/png";
        if (last.endsWith(".json")) return "application/json";
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File file = fileFor(uri);
        if (file == null || !file.exists()) return null;
        if (projection == null) projection = new String[]{"_display_name", "_size"};
        MatrixCursor cursor = new MatrixCursor(projection, 1);
        Object[] row = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            if ("_display_name".equals(projection[i])) {
                row[i] = file.getName();
            } else if ("_size".equals(projection[i])) {
                row[i] = file.length();
            } else {
                row[i] = null;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = fileFor(uri);
        if (file == null) {
            throw new FileNotFoundException("허용되지 않은 주소: " + uri);
        }
        int flags = ParcelFileDescriptor.MODE_READ_ONLY;
        if (mode != null && (mode.contains("w") || mode.contains("r+") || mode.contains("rw"))) {
            flags = ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE;
        }
        return ParcelFileDescriptor.open(file, flags);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    /** 앱 캐시 폴더 안의 파일을 가리키는 content:// 주소를 만든다. */
    public static Uri uriForCacheFile(Context context, File file) {
        Uri.Builder builder = new Uri.Builder()
                .scheme("content")
                .authority(context.getPackageName() + AUTHORITY_SUFFIX)
                .appendPath("cache");
        String cacheRoot = context.getCacheDir().getAbsolutePath();
        String path = file == null ? "" : file.getAbsolutePath();
        if (path.startsWith(cacheRoot)) {
            for (String seg : path.substring(cacheRoot.length()).split("/")) {
                if (seg.length() > 0) builder.appendPath(seg);
            }
        } else if (file != null) {
            builder.appendPath(file.getName());
        }
        return builder.build();
    }

    private File fileFor(Uri uri) {
        if (uri == null) return null;
        List<String> segments = uri.getPathSegments();
        if (segments == null || segments.size() < 2) return null;
        Map<String, File> map = roots;
        if (map == null) {
            Context context = getContext();
            if (context == null) return null;
            map = readRoots(context);
            roots = map;
        }
        File file = map.get(segments.get(0));
        if (file == null) return null;
        for (int i = 1; i < segments.size(); i++) {
            String seg = segments.get(i);
            if (seg == null || !seg.matches(SEGMENT_PATTERN) || seg.contains("..")) return null;
            file = new File(file, seg);
        }
        return file;
    }

    private static Map<String, File> readRoots(Context context) {
        Map<String, File> map = new HashMap<>();
        XmlResourceParser parser = null;
        try {
            parser = context.getResources().getXml(R.xml.file_paths);
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = parser.getName();
                    String name = parser.getAttributeValue(null, "name");
                    String path = parser.getAttributeValue(null, "path");
                    File base = baseFor(context, tag);
                    if (base != null && name != null) {
                        if (path == null || path.equals(".") || path.equals("/")) path = "";
                        while (path.startsWith("/")) path = path.substring(1);
                        File root = path.isEmpty() ? base : new File(base, path);
                        map.put(name, root);
                    }
                }
                event = parser.next();
            }
        } catch (Throwable ignored) {
        } finally {
            if (parser != null) {
                try { parser.close(); } catch (Throwable ignored) {}
            }
        }
        return map;
    }

    private static File baseFor(Context context, String tag) {
        if (tag == null) return null;
        switch (tag) {
            case "cache-path":
                return context.getCacheDir();
            case "files-path":
                return context.getFilesDir();
            case "external-cache-path":
                return context.getExternalCacheDir();
            case "external-files-path":
                return context.getExternalFilesDir(null);
            case "external-path":
                return Environment.getExternalStorageDirectory();
            default:
                return null;
        }
    }
}
