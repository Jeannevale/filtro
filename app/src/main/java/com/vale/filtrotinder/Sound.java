package com.vale.filtrotinder;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;

/** Segnale acustico: il suono di notifica del telefono, quindi rispetta volume e modalità silenziosa. */
final class Sound {
    private static Ringtone current;   // riferimento tenuto, altrimenti il suono può interrompersi

    private Sound() {}

    static void play(Context c) {
        try {
            if (current != null) current.stop();
            current = RingtoneManager.getRingtone(c.getApplicationContext(),
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION));
            if (current == null) return;
            current.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            current.play();
        } catch (Exception ignored) { }
    }
}
