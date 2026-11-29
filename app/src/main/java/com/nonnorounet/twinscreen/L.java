package com.nonnorounet.twinscreen;

import android.content.Context;

import java.util.HashMap;
import java.util.Locale;

/** In-app EN / FR strings (English default). */
final class L {
    private L() {}

    private static final HashMap<String, String[]> M = new HashMap<>();
    static volatile String lang = "en";

    private static void p(String k, String en, String fr) {
        M.put(k, new String[]{en, fr});
    }

    static {
        p("which", "Which device is this?", "Quel est cet appareil ?");
        p("role_phone", "📱  Phone — share this screen", "📱  Téléphone — partager cet écran");
        p("role_tablet", "💻  Tablet — show a phone", "💻  Tablette — afficher un téléphone");
        p("net_hint", "Both devices must be on the same Wi-Fi, or the tablet must be connected to the phone's hotspot. Internet keeps working on both.",
                "Les deux appareils doivent être sur le même Wi-Fi, ou la tablette connectée au point d'accès du téléphone. Internet reste disponible sur les deux.");
        p("waiting", "Waiting for the tablet…", "En attente de la tablette…");
        p("connected_to", "Connected to %s", "Connecté à %s");
        p("pin", "PIN", "Code PIN");
        p("address", "Address: ", "Adresse : ");
        p("host_hint", "On the tablet, open Twinscreen, choose Tablet, pick this phone and type the PIN.",
                "Sur la tablette, ouvrez Twinscreen, choisissez Tablette, sélectionnez ce téléphone et saisissez le code PIN.");
        p("enable_touch", "Enable touch control", "Activer le contrôle tactile");
        p("touch_hint", "In Accessibility › Installed apps, turn on Twinscreen. If it's greyed out: App info › ⋮ › Allow restricted settings, then try again.",
                "Dans Accessibilité › Applis installées, activez Twinscreen. S'il est grisé : Infos sur l'appli › ⋮ › Autoriser les paramètres restreints, puis réessayez.");
        p("touch_on", "✓ Touch control on", "✓ Contrôle tactile activé");
        p("audio_on", "✓ Sound shared", "✓ Son partagé");
        p("audio_off", "Sound not shared (microphone permission refused)", "Son non partagé (autorisation micro refusée)");
        p("send_files", "Send files", "Envoyer des fichiers");
        p("hotspot", "Hotspot settings", "Réglages du point d'accès");
        p("stop", "Stop sharing", "Arrêter le partage");
        p("nearby", "Phones found", "Téléphones trouvés");
        p("searching", "Searching… (or enter the address below)", "Recherche… (ou saisissez l'adresse ci-dessous)");
        p("use_hotspot", "I'm on the phone's hotspot", "Je suis sur le point d'accès du téléphone");
        p("no_gateway", "No hotspot detected. Connect this tablet to the phone's hotspot first.",
                "Aucun point d'accès détecté. Connectez d'abord la tablette au point d'accès du téléphone.");
        p("addr_hint", "Phone address (e.g. 192.168.1.20)", "Adresse du téléphone (ex. 192.168.1.20)");
        p("pin_hint", "6-digit PIN shown on the phone", "Code PIN à 6 chiffres affiché sur le téléphone");
        p("connect", "Connect", "Se connecter");
        p("back", "← Back", "← Retour");
        p("connecting", "Connecting…", "Connexion…");
        p("cancel", "Cancel", "Annuler");
        p("open_mirror", "Open mirror", "Ouvrir le miroir");
        p("disconnect", "Disconnect", "Se déconnecter");
        p("err_pin", "Wrong PIN.", "Code PIN incorrect.");
        p("err_locked", "Too many wrong PINs. Try again in %d s.", "Trop de codes incorrects. Réessayez dans %d s.");
        p("err_busy", "This phone is already connected to another device.", "Ce téléphone est déjà connecté à un autre appareil.");
        p("err_connect", "Couldn't reach the phone. Check that both devices are on the same network and that sharing is on.",
                "Impossible de joindre le téléphone. Vérifiez que les deux appareils sont sur le même réseau et que le partage est lancé.");
        p("err_lost", "Connection lost.", "Connexion perdue.");
        p("err_port", "Couldn't open the connection. Restart the app and try again.", "Impossible d'ouvrir la connexion. Relancez l'appli et réessayez.");
        p("err_capture", "Screen sharing couldn't start.", "Le partage d'écran n'a pas pu démarrer.");
        p("capture_denied", "Screen sharing was cancelled.", "Partage d'écran annulé.");
        p("bad_attempt", "⚠ Someone just entered a wrong PIN.", "⚠ Quelqu'un vient de saisir un mauvais code PIN.");
        p("not_connected", "Not connected to another device.", "Aucun appareil connecté.");
        p("sending", "Sending %s… %d%%", "Envoi de %s… %d %%");
        p("receiving", "Receiving %s… %d%%", "Réception de %s… %d %%");
        p("received", "Received: %s (Downloads/Twinscreen)", "Reçu : %s (Téléchargements/Twinscreen)");
        p("sent", "Sent: %s", "Envoyé : %s");
        p("send_failed", "Transfer failed.", "Échec du transfert.");
        p("notif_host", "Sharing screen · PIN %s", "Partage d'écran · PIN %s");
        p("notif_join", "Connected to %s", "Connecté à %s");
        p("no_control", "Touch control is off on the phone.", "Le contrôle tactile est désactivé sur le téléphone.");
        p("fit", "Fit", "Ajusté");
        p("true_size", "1:1", "1:1");
        p("too_big", "Too big for this screen at true size — fitted instead.", "Trop grand pour cet écran en taille réelle — ajusté.");
        p("need_address", "Enter the phone's address.", "Saisissez l'adresse du téléphone.");
        p("need_pin", "Enter the 6-digit PIN.", "Saisissez le code PIN à 6 chiffres.");
        p("float_btn", "⧉  Floating window", "⧉  Fenêtre flottante");
        p("float_perm", "Allow \"Display over other apps\" for Twinscreen, then tap again. On Xiaomi, also allow \"Display pop-up windows\".",
                "Autorisez « Afficher par-dessus les autres applis » pour Twinscreen, puis réessayez. Sur Xiaomi, autorisez aussi « Afficher les fenêtres pop-up ».");
        p("sending_title", "Sending to the other device…", "Envoi vers l'autre appareil…");
    }

    static void load(Context c) {
        lang = c.getSharedPreferences("tws", Context.MODE_PRIVATE).getString("lang", "en");
    }

    static void set(Context c, String l) {
        lang = l;
        c.getSharedPreferences("tws", Context.MODE_PRIVATE).edit().putString("lang", l).apply();
    }

    static String t(String k) {
        String[] v = M.get(k);
        if (v == null) return k;
        return "fr".equals(lang) ? v[1] : v[0];
    }

    static String f(String k, Object... args) {
        return String.format(Locale.ROOT, t(k), args);
    }
}
