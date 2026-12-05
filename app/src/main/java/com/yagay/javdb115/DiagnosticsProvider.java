package com.yagay.javdb115;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import java.util.HashSet;
import java.util.Set;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.regex.Pattern;

public final class DiagnosticsProvider extends ContentProvider {
    static final Uri URI = Uri.parse("content://com.yagay.javdb115.diagnostics");
    static final String TARGET = "xxx.pornhub.fuck";
    static final int BATCH_SIZE = 24;
    private static final Uri Y115_MATCH = Uri.parse("content://com.yagay.y115.magnetindex/javdb-match");
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{40}");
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
        if ("probe_config".equals(method)) {
            Bundle result = new Bundle();
            result.putBoolean("enabled", DiagnosticsStore.enabled(context) && DiagnosticsStore.deepEnabled(context));
            result.putBoolean("web_lookup", DiagnosticsStore.webLookupEnabled(context));
            return result;
        }
        if ("match".equals(method)) {
            ArrayList<String> hashes = extras == null ? null : extras.getStringArrayList("hashes");
            if (hashes == null || hashes.size() > 256 || hashes.stream().anyMatch(
                    h -> h == null || !HASH.matcher(h).matches()))
                throw new IllegalArgumentException("Invalid hash batch");
            return match(context, hashes);
        }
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

    // The incoming caller has already passed package + signing certificate verification.
    // Query as the explicitly authorized companion, not as the injected host UID.
    private Bundle match(Context context, ArrayList<String> hashes) {
        Bundle reply = new Bundle();
        ArrayList<String> matches = new ArrayList<>();
        String status = "protocol_error";
        long identity = Binder.clearCallingIdentity();
        try {
            if (context.getPackageManager().resolveContentProvider(Y115_MATCH.getAuthority(), 0) == null) {
                status = "provider_missing";
            } else {
                try (Cursor cursor = context.getContentResolver().query(
                        Y115_MATCH, null, null, hashes.toArray(new String[0]), null)) {
                    if (cursor == null) status = "null_cursor";
                    else if (cursor.getColumnIndex("status") >= 0 && cursor.getColumnIndex("hash") >= 0
                            && cursor.moveToFirst() && "".equals(cursor.getString(0))) {
                        String declared = cursor.getString(1);
                        if (Set.of("ready", "disabled", "unavailable").contains(declared)) status = declared;
                        if ("ready".equals(status)) {
                            Set<String> wanted = new HashSet<>(hashes);
                            while (cursor.moveToNext()) {
                                if (!"matched".equals(cursor.getString(1)) || !wanted.remove(cursor.getString(0))) {
                                    status = "protocol_error";
                                    break;
                                }
                                matches.add(cursor.getString(0));
                            }
                        }
                    }
                }
            }
        } catch (SecurityException error) {
            status = "permission_denied";
        } catch (IllegalArgumentException error) {
            status = "endpoint_unsupported";
        } catch (RuntimeException error) {
            status = "provider_error";
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
        if (!"ready".equals(status)) matches.clear();
        reply.putString("status", status);
        reply.putStringArrayList("matches", matches);
        return reply;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { throw new UnsupportedOperationException(); }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
}
