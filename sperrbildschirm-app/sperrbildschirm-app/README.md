# Sperrbildschirm-App

Täglich ein neues Retro-Paint-Bild als Sperrbildschirm: zufällige Schrift und zufälliges Clipart
von einem Nextcloud-Server, Wochentag und Datum in der Tagesschrift.

## APK bekommen

1. Dieses Projekt in ein GitHub-Repository hochladen (privat reicht).
2. Unter "Actions" läuft "APK bauen" automatisch (etwa 3 bis 5 Minuten).
3. Unter "Releases" liegt danach `app-debug.apk`. Auf dem Handy herunterladen und installieren
   (Android fragt einmal nach der Erlaubnis, Apps aus dem Browser zu installieren).

## Einrichten in der App

- Ordner mit Schriften und Clipart: Nextcloud-WebDAV-Adresse des Ordners, zum Beispiel
  `https://cloud.example.com/remote.php/dav/files/NAME/Schriften/`
  Die Basisadresse zeigt Nextcloud unter Dateien, Einstellungen, WebDAV.
- Benutzername: dein Nextcloud-Name.
- App-Passwort: in Nextcloud unter Einstellungen, Sicherheit, "Neues App-Passwort erstellen".
  Nicht das normale Passwort verwenden.
- "Speichern und täglich aktivieren" drücken. Danach setzt die App sofort ein Bild und jeden Tag
  kurz nach Mitternacht ein neues.

Unterordner werden mit durchsucht. Pro Tag lädt die App nur eine Schrift und ein Clipart, der Rest bleibt auf dem Server.
Nutze `https://`, damit das App-Passwort nicht im Klartext übertragen wird.
