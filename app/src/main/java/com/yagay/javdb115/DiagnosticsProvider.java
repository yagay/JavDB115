package com.yagay.javdb115;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.regex.Pattern;

public final class DiagnosticsProvider extends ContentProvider {
    static final Uri URI = Uri.parse("content://com.yagay.javdb115.diagnostics");
    static final String TARGET = "xxx.pornhub.fuck";
    static final int BATCH_SIZE = 24;
    private static final byte[] CERTIFICATE = HexFormat.of().parseHex(
            "23952c015d33464d547d62e5297f6fae75385ea30f8950adce04899cb5e1252d");
    private static final Pattern EVENT = Pattern.compile(
            "[a-z][a-z0-9_]{1,47}(?: [a-z0-9_]{1,24}=[A-Za-z0-9_.-]{1,48}){0,10}");

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null) throw new IllegalStateException("Diagnostics unavailable");
        PackageManager packages = context.getPackageManager();
        if (!TARGET.equals(getCallingPackage()) ||
                !packages.hasSigningCertificate(Binder.getCallingUid(), CERTIFICATE, PackageManager.CERT_INPUT_SHA256))
            throw new SecurityException("Unauthorized caller");
        if (!"append".equals(method)) throw new UnsupportedOperationException();
        ArrayList<String> rows = extras == null ? null : extras.getStringArrayList("events");
        if (rows == null || rows.size() > BATCH_SIZE)
            throw new IllegalArgumentException("Invalid event batch");
        var accepted = new ArrayList<String>(rows.size());
        for (String row : rows) {
            if (row != null && row.length() <= 420 && EVENT.matcher(row).matches()) accepted.add(row);
        }
        Bundle result = new Bundle();
        try {
            result.putBoolean("stored", DiagnosticsStore.append(context, accepted));
            result.putInt("rejected", rows.size() - accepted.size());
        } catch (IOException error) {
            throw new IllegalStateException("Diagnostic storage failure", error);
        }
        return result;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { throw new UnsupportedOperationException(); }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
}
