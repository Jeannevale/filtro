package com.vale.filtrotinder;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;

/** Segnale acustico: quello di Filtro o un tono scelto da Vale; rispetta volume e modalità silenziosa. */
final class Sound {
    private static Ringtone current;   // riferimento tenuto, altrimenti il suono può interrompersi

    private Sound() {}

    static void play(Context c) {
        try {
            if (current != null) current.stop();
            String chosen = Store.setting(c, "soundUri", "");
            current = chosen.isEmpty() ? null
                    : RingtoneManager.getRingtone(c.getApplicationContext(), Uri.parse(chosen));
            if (current == null) current = RingtoneManager.getRingtone(c.getApplicationContext(),
                    Uri.parse("android.resource://" + c.getPackageName() + "/" + R.raw.filtro));
            if (current == null) return;
            current.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            current.play();
        } catch (Exception ignored) { }
    }
}
