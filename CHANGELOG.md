<div align="center">

<img src="https://cdn.jsdelivr.net/gh/twitter/twemoji@14.0.2/assets/svg/1f1e9-1f1ea.svg" width="18" alt="DE"> <b>Deutsch</b> &nbsp;·&nbsp; <img src="https://cdn.jsdelivr.net/gh/twitter/twemoji@14.0.2/assets/svg/1f1ec-1f1e7.svg" width="18" alt="GB"> <a href="CHANGELOG.en.md">English</a>

<img src="docs/icon.png" width="72" alt="Gimbo Weather">

# Änderungen

**Alle Neuerungen in Gimbo Weather, die neueste Version zuerst.**

[README](README.md)

</div>

## 1.3.0

- Einstellungen › Zuverlässigkeit nennt jetzt den Grund, wenn das Handy im Hintergrund länger nichts geladen hat: kein Netz, mit Uhrzeit ab Android 16, oder vom Handy beendet. Dazu kommt der passende Rat, auf Xiaomi-Handys mit Knopf zum Autostart

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-de-3.svg" alt="3 Fehlerbehebungen – Liste anzeigen"></picture></summary>

<br>

| Bereich | Was jetzt besser ist |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Zuverl%C3%A4ssigkeit-22C55E?style=flat-square" alt="Zuverlässigkeit"></picture> | Nach einer langen Lücke zeigt der letzte Balken erst dann einen vollen Strich, wenn wirklich wieder geladen wurde. Bisher genügte es, die App zu öffnen |
| <picture><img src="https://img.shields.io/badge/Zuverl%C3%A4ssigkeit-22C55E?style=flat-square" alt="Zuverlässigkeit"></picture> | Die Seite rät nicht mehr dazu, den Akku auf „Nicht eingeschränkt“ zu stellen, wenn das schon so eingestellt ist |
| <picture><img src="https://img.shields.io/badge/Darstellung-8B5CF6?style=flat-square" alt="Darstellung"></picture> | Bei sehr großer Schrift ist die Beschriftung der unteren Leiste wieder ganz zu lesen |

</details>

## 1.2.1

- Zwei Handys können in denselben Ordner sichern: Dort entsteht nicht mehr jeden Tag eine weitere Datei, und verschwinden auf einem die Orte, bleibt sein voriger Stand erhalten

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-de-2.svg" alt="2 Fehlerbehebungen – Liste anzeigen"></picture></summary>

<br>

| Bereich | Was jetzt besser ist |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | Verlässt du die Android-Frage zum Update und versuchst es später noch einmal, klappt das jetzt. Bisher tat „Update“ dann nichts |
| <picture><img src="https://img.shields.io/badge/Sicherung-14B8A6?style=flat-square" alt="Sicherung"></picture> | Ist beim Laden einer Sicherung der Speicher voll, bleibt die Warnung stehen, und die App speichert nach, sobald wieder Platz ist |

</details>

## 1.2.0

- Neues Handy oder App neu installiert: „Sicherung laden“ steht gleich auf dem Startbild. Orte und Einstellungen sind sofort wieder da, ohne vorher einen Ort anzulegen

## 1.1.2

- Karten laden schneller: Radar und Satellit kommen gleichzeitig statt nacheinander, und das vorige Satellitenbild bleibt stehen, bis das neue da ist
- Stürme sind sofort da: Liste und Zugbahnen vom letzten Mal erscheinen gleich beim Öffnen und bleiben auch ohne Netz

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-de-10.svg" alt="10 Fehlerbehebungen – Liste anzeigen"></picture></summary>

<br>

| Bereich | Was jetzt besser ist |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Karte-10B981?style=flat-square" alt="Karte"></picture> | Die Uhrzeit am Satellitenbild passt immer zum gezeigten Bild. Bisher war sie die Hälfte der Zeit zehn Minuten zu neu |
| <picture><img src="https://img.shields.io/badge/St%C3%BCrme-8B5CF6?style=flat-square" alt="Stürme"></picture> | Bleibt ein Sturm lange offen, holt die Karte beim Zurückkehren ein frisches Satellitenbild |
| <picture><img src="https://img.shields.io/badge/Orte-F59E0B?style=flat-square" alt="Orte"></picture> | Ein neuer Ort zeigt sein Wetter sofort und wartet nicht mehr auf Warnungen und Luftwerte |
| <picture><img src="https://img.shields.io/badge/Widgets-EC4899?style=flat-square" alt="Widgets"></picture> | Das Radar-Widget zeigt auch in Ostasien und Australien Wolken unter dem Regen |
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | Automatische Updates warten, bis die App geschlossen ist, statt sie mitten in der Benutzung zu beenden |
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | Bricht das Netz beim automatischen Update ab, versucht es die App noch am selben Tag wieder |
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | Eine abgebrochene frühere Installation erscheint nicht mehr als Fehler der neuen |
| <picture><img src="https://img.shields.io/badge/Sicherung-14B8A6?style=flat-square" alt="Sicherung"></picture> | „Mein Standort“ gilt nach dem Laden einer Sicherung für den jetzigen Punkt. Fehlt die Erlaubnis dafür, fragt die App danach |
| <picture><img src="https://img.shields.io/badge/Sicherung-14B8A6?style=flat-square" alt="Sicherung"></picture> | Fehlen in der täglichen Sicherung plötzlich die meisten Orte, bleibt der vorige Stand mit Datum im Ordner liegen |
| <picture><img src="https://img.shields.io/badge/Sicherung-14B8A6?style=flat-square" alt="Sicherung"></picture> | Ist der Speicher voll, sagt die App, dass die geladene Sicherung nicht gespeichert wurde |

</details>

## 1.1.1

- Die Farbskala der Temperaturkarte stimmt: 0° steht jetzt unter der Farbe, die die Karte bei 0° zeigt

## 1.1.0

- Karte für unterwegs: Regen, Wind, Temperatur und Luftdruck für 48 Stunden rund um den gewählten Ort, auch ohne Netz. Radar und Satellit lassen sich vor der Abfahrt dazuladen
- Nachtruhe: nachts kommen nur Unwetter- und Sturmwarnungen und was du erlaubst, zum Aufstehen ist alles frisch
- Zuverlässigkeit: zeigt, wann die App zuletzt im Hintergrund nachgesehen hat, und führt zur passenden Einstellung, wenn das Handy sie bremst

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-de-3.svg" alt="3 Fehlerbehebungen – Liste anzeigen"></picture></summary>

<br>

| Bereich | Was jetzt besser ist |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Karte-10B981?style=flat-square" alt="Karte"></picture> | Die Karte zeigt ihre Bilder auch, wenn das Handy keinen freien Speicher mehr hat oder der Cache geleert wurde |
| <picture><img src="https://img.shields.io/badge/Akku-22C55E?style=flat-square" alt="Akku"></picture> | Im Hintergrund lädt die App nur noch, was gebraucht wird: weniger Daten, vor allem bei mehreren Orten und trockenem Wetter |
| <picture><img src="https://img.shields.io/badge/Akku-22C55E?style=flat-square" alt="Akku"></picture> | Im Energiesparmodus ruhen Regen und Schnee auf der Startseite |

</details>

## 1.0.0

- Routenwetter: Start, Ziel und Abfahrt wählen, die Karte zeigt, wo unterwegs Regen, Schnee, Glätte oder Sturm wartet, und wann es besser wäre
- Wie sicher ist die Vorhersage? 51 Rechnungen zeigen für jeden der 15 Tage die mögliche Spanne
- Wolkenfilm: das Satellitenbild der letzten sechs Stunden zum Abspielen
- Lebendiger Hintergrund: die Landschaft auf dem Startbildschirm folgt Uhrzeit und Wetter, auf Wunsch mit Tagesbogen
- Regen-Countdown auf dem Sperrbildschirm: zählt, bis der Regen kommt oder aufhört
- Neue Hinweise für Frost, Hitze und starken Pollenflug, Pollenarten einzeln wählbar
- Meer und Seen: Wassertemperatur und Wellen an der Küste, Temperatur von 77 Seen rund um die Alpen
- Wetterbild teilen: die Landschaft mit Tagesbogen und fünf Tagen als Bild verschicken
- Kachel für die Schnelleinstellungen und Abkürzungen am App-Symbol zu Radar, Route, Stürmen und Orten

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-de-4.svg" alt="4 Fehlerbehebungen – Liste anzeigen"></picture></summary>

<br>

| Bereich | Was jetzt besser ist |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Vorhersage-0EA5E9?style=flat-square" alt="Vorhersage"></picture> | Regen, Böen und Wettersymbol stehen bei der richtigen Stunde. Bisher erschienen sie eine Stunde zu spät, auch auf der Karte, der Regen auf die Viertelstunde außerhalb des Alpenraums 15 Minuten |
| <picture><img src="https://img.shields.io/badge/Vorhersage-0EA5E9?style=flat-square" alt="Vorhersage"></picture> | Ein paar Tropfen gelten nicht mehr als Beginn des Regens und eine trockene Viertelstunde nicht mehr als sein Ende |
| <picture><img src="https://img.shields.io/badge/Hinweise-F59E0B?style=flat-square" alt="Hinweise"></picture> | Jeder Ort bekommt seine eigenen Hinweise, und sie verschwinden, wenn man ihn entfernt |
| <picture><img src="https://img.shields.io/badge/Darstellung-8B5CF6?style=flat-square" alt="Darstellung"></picture> | Uhr und Akku bleiben in der Live-Karte lesbar, wenn man im hellen Design nach unten scrollt |

</details>

## 0.1.1

- Neues Icon und Banner im Stil der Gimbo-Familie
- Ortssuche findet Orte auch unter ihrem deutschen Namen, wenn das Handy eine andere Sprache hat, große Orte zuerst

<details>
<summary><picture><img align="absmiddle" src="https://cdn.jsdelivr.net/gh/Hiarni/Gimbo-Weather@main/docs/badges/fix-de-5.svg" alt="5 Fehlerbehebungen – Liste anzeigen"></picture></summary>

<br>

| Bereich | Was jetzt besser ist |
|:--|:--|
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | Beim ersten Update fragt die App zuerst nach der Erlaubnis und installiert danach von selbst weiter, statt abzubrechen |
| <picture><img src="https://img.shields.io/badge/Updates-3B82F6?style=flat-square" alt="Updates"></picture> | Die Suche nach Updates versucht es bei einem Aussetzer noch einmal und nennt den Grund, statt immer „Keine Verbindung“ zu melden |
| <picture><img src="https://img.shields.io/badge/Wetter-0EA5E9?style=flat-square" alt="Wetter"></picture> | Antwortet eine Nebenquelle nicht (Luft, Warnungen, Rückblick), erscheint die Vorhersage trotzdem nach wenigen Sekunden |
| <picture><img src="https://img.shields.io/badge/Widgets-F59E0B?style=flat-square" alt="Widgets"></picture> | Das Datum im Uhr-Widget steht in der Reihenfolge der Handysprache, auch wenn die App eine andere Sprache hat |
| <picture><img src="https://img.shields.io/badge/Karte-10B981?style=flat-square" alt="Karte"></picture> | Nach dem Zurückstellen der Uhr laden Radar, Stürme und Polarlicht wieder rechtzeitig nach |

</details>

## 0.1.0

- Startseite mit Tagesbogen über einer Landschaft, die Uhrzeit und Wetter folgt; am Bogen ziehen zeigt spätere Stunden
- Drei Darstellungen: „Sonder“, „Ruhige Karten“ und „Live-Karte“, dazu hell, dunkel und eigenes Foto
- Karte mit Radar und Vorhersage, Satellit, Tagesfoto, Blitzen, Wind, Temperatur und Luftdruck in hoher Auflösung
- Wirbelstürme weltweit mit Zugbahn auf dem Satellitenbild, dazu ein Archiv der stärksten Stürme
- 15 Tage, Regen auf die Viertelstunde, Luftqualität, Pollen, Bergwetter mit Schneefallgrenze und Vergleich der Wettermodelle
- Rat für den Tag: Kleidung, Lüften, bestes Zeitfenster, Vergleich mit gestern und vor einem Jahr
- Reiseansicht: mehrere Orte nebeneinander, der schönste je Tag markiert
- Hinweise bei Unwetter, Regen, Blitzen in der Nähe, Sturm, Polarlicht und Goldener Stunde, einzeln schaltbar
- Neun Widgets, je Widget einstellbar
- Sicherung von Hand und täglich, signierte Updates direkt von GitHub
