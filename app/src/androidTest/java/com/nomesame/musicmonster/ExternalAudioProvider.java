package com.nomesame.musicmonster;

/** Non-exported, test-APK-only provider with synthetic silent PCM; no user files. */
public class ExternalAudioProvider extends android.content.ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public String getType(android.net.Uri uri) { return "audio/wav"; }
    @Override public android.database.Cursor query(android.net.Uri uri, String[] projection,
            String selection, String[] args, String order) {
        android.database.MatrixCursor cursor = new android.database.MatrixCursor(
            new String[] {android.provider.OpenableColumns.DISPLAY_NAME});
        cursor.addRow(new Object[] {"Owned " + uri.getLastPathSegment() + ".wav"});
        return cursor;
    }
    @Override public android.os.ParcelFileDescriptor openFile(android.net.Uri uri, String mode)
            throws java.io.FileNotFoundException {
        if (!mode.equals("r") || !("first".equals(uri.getLastPathSegment()) || "second".equals(uri.getLastPathSegment())))
            throw new java.io.FileNotFoundException();
        int bytes = 8000 * 2 * 60;
        java.nio.ByteBuffer wav = java.nio.ByteBuffer.allocate(44 + bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        wav.put(new byte[]{'R','I','F','F'}).putInt(36 + bytes).put(new byte[]{'W','A','V','E','f','m','t',' '})
            .putInt(16).putShort((short)1).putShort((short)1).putInt(8000).putInt(16000)
            .putShort((short)2).putShort((short)16).put(new byte[]{'d','a','t','a'}).putInt(bytes);
        return openPipeHelper(uri, "audio/wav", null, wav.array(), (output, ignoredUri, type, options, data) -> {
            try (java.io.FileOutputStream stream = new java.io.FileOutputStream(output.getFileDescriptor())) {
                stream.write(data);
            } catch (java.io.IOException ignored) { /* Reader can close during access preflight. */ }
        });
    }
    @Override public android.net.Uri insert(android.net.Uri u, android.content.ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(android.net.Uri u, android.content.ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(android.net.Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
}
