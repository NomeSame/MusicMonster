package com.nomesame.musicmonster;

/** Runs under the test APK's own UID, like a separate file manager. */
public class ExternalAudioCaller extends android.app.Activity {
    @Override public void onCreate(android.os.Bundle saved) {
        super.onCreate(saved);
        String target = getIntent().getStringExtra("target");
        if (target == null || !target.endsWith(".validation")) throw new IllegalArgumentException();
        android.net.Uri uri = android.net.Uri.parse("content://" + getPackageName()
            + ".external-audio/" + getIntent().getStringExtra("track"));
        android.content.Intent view = new android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, "audio/wav").setPackage(target)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        view.setClipData(android.content.ClipData.newRawUri("Owned audio", uri));
        startActivity(android.content.Intent.createChooser(view, "Owned audio test"));
        finish();
    }
}
