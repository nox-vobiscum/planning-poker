# Planning Poker – Benutzerhandbuch

Dieses Handbuch beschreibt die aktuelle Bedienung von [planning-poker.at](https://planning-poker.at/). Story Points sind relative Größen und keine allgemeingültige Umrechnung in Stunden oder Tage.

## Schnellstart

1. Wähle auf der Startseite „Raum erstellen“ und gib deinen Namen ein. Ein Raumname ist optional; der Raum bekommt automatisch eine Raum-ID aus 5 Zeichen (zum Beispiel `K7M2P`). Einem bestehenden Raum trittst du unter „Raum beitreten“ mit seiner ID bei, Groß- und Kleinschreibung ist egal.
2. Öffne „Raum teilen“ über den Teilen-Button neben dem Raumnamen (am Handy im Menü). Dort kopierst du den Einladungslink, zeigst den QR-Code oder sendest den Link am Handy direkt weiter. Bei dauerhaften Räumen ist „Ohne PIN“ vorausgewählt; nur der Host kann „Mit PIN“ wählen. Den Raumnamen kannst du jederzeit im Menü ändern, die ID bleibt gleich.
3. Konfiguriere bei Bedarf Schätzthema, Kartensatz, Spezialkarten und automatisches Aufdecken.
4. Alle aktiv Mitschätzenden wählen verdeckt eine Karte. Die Auswahl kann bis zum Aufdecken geändert werden.
5. Der Host deckt auf und startet nach der Diskussion eine neue Runde.

Es gibt keine öffentliche Raumliste. Bewahre Link oder Raum-ID auf, wenn du zurückkehren möchtest.

## Oberfläche und Einstellungen

Die Raumansicht zeigt Raumdaten, das aktuelle Schätzthema, die Teilnehmerliste, Ergebnisse und das Kartenraster. Host-Aktionen erscheinen nur bei entsprechender Berechtigung.

- **Desktop:** Sprache und Darstellung befinden sich im Header.
- **Smartphone:** Sprache und Darstellung befinden sich im Menü.
- **Darstellung:** Hell, Dunkel oder System.
- **Abstimmung:** Die Karten sind kompakt; ein kleiner Hinweis „x / y abgestimmt“ neben „Karten aufdecken“ zeigt den Fortschritt ohne Namen. Nach dem Aufdecken weichen die Karten dem Ergebnis: Durchschnitt, Median und Spanne, die Verteilung der Stimmen (mit der Anzahl derjenigen, die nicht abgestimmt haben) und bei Konsens ein hervorgehobener Konsens-Block. Auf dem Smartphone liegen Karten und Host-Schaltflächen in einer Leiste am unteren Bildschirmrand; die Kartenreihe wird seitlich gewischt (die nächste Karte ragt immer hinein und ein dünner Balken zeigt die Position).
- **Neue Runde:** Ist ein Thema eingetragen, wählt der Host zwischen „Neue Runde, gleiches Thema“ und „Neue Runde, neues Thema“. Die zweite Aktion entfernt das Thema samt Link. Ohne Thema gibt es nur „Neue Runde“. Das gilt auch, wenn der Host das Thema nach dem Aufdecken schon geändert hat; das geänderte Thema bleibt dann stehen.
- **Schätzthema:** wird immer angezeigt; der Host kann Titel und optionalen Ticket-Link bearbeiten oder entfernen.
- **Historie:** Der Reiter „Historie“ (Desktop) oder das Symbol im Header (Smartphone) listet jede aufgedeckte Runde, siehe [Historie der Runden](#historie-der-runden). Der Host kann die Aufzeichnung unter „Historie merken“ ausschalten.
- **Automatisches Aufdecken:** Karten werden aufgedeckt, sobald alle aktiven, mitstimmenden Personen eine reguläre Schätzkarte gewählt haben. Zuschauende und Inaktive zählen nicht; Spezialkarten lösen das automatische Aufdecken nicht aus.

## Kartensätze

| Kartensatz | Werte |
|---|---|
| Fibonacci (Scrum Basic) | `1, 2, 3, 5, 8, 13, 20, 40` |
| Fibonacci (Scrum erweitert), Vorgabe in neuen Räumen | `0, ½, 1, 2, 3, 5, 8, 13, 20, 40, 100, ∞` |
| Fibonacci (mathematisch) | `0, 1, 2, 3, 5, 8, 13, 21, 34, 55, 89` |
| Zweierpotenzen | `2, 4, 8, 16, 32, 64, 128` |
| T-Shirt-Größen | `XXS, XS, S, M, L, XL, XXL` |

Eine `5` bedeutet in einem numerischen Satz mehr relativen Aufwand oder höhere Komplexität als eine `3`. Welche Vergleichsaufgaben dazu passen, vereinbart das Team selbst.

Die Fragezeichen-Karte steht für eine offene Einschätzung. Zusätzlich kann der Host aktivieren: Kaffee (Pause), Sprechblase (eigenes Gespräch), Teleskop (Spike/Exploration), Warten (Voraussetzung), Link (Abhängigkeit), Warnung (Risiko) und Ziel (Relevanz/Ausrichtung). Spezialkarten sind nicht numerisch und fließen nicht in Durchschnitt, Median oder Spanne ein. Ihre Symbole sind getönt: blau für Karten mit Klärungsbedarf (Fragezeichen, Sprechblase, Teleskop, Ziel), warmes Rot für Blocker (Warten, Link, Warnung) und neutral für Kaffee. Nach dem Aufdecken zählt eine Zeile unter dem Ergebnis Blocker, Klärungsbedarf und Pausen. Im Kartensatz folgen die Spezialkarten der Menü-Reihenfolge: zuerst das Fragezeichen, dann Kaffee, die Klärungs- und die Blocker-Karten.

## Teilnehmerstatus

Das Ergebnis einer Runde steht mit dem Aufdecken durch den Host fest: Jede Stimme, die in diesem Moment gezählt wurde, bleibt im Ergebnis – auch wenn das Gerät danach in den Ruhezustand geht oder der Browser geschlossen wird. Stimmen nach dem Aufdecken werden ignoriert. In der nächsten Runde zählen nur Teilnehmende, die dann aktiv sind.

- Eine neutrale Sanduhr bedeutet: Eine aktive Person hat noch keine Karte gewählt.
- Nach verdeckter Stimmabgabe zeigt eine Markierung nur, dass abgestimmt wurde; der Wert bleibt bis zum Aufdecken verborgen.
- Nach dem Aufdecken wird die gewählte Karte angezeigt.
- Ein neutraler Strich kennzeichnet Zuschauende ohne Stimme.
- Inaktive oder getrennte Personen werden gedämpft dargestellt und nehmen nicht aktiv an der Abstimmung teil.

## Ergebnisse

Nur numerische Stimmen von aktiven, mitstimmenden Personen werden berücksichtigt:

- **Durchschnitt:** arithmetischer Mittelwert.
- **Median:** mittlerer Wert der sortierten Stimmen; ab zwei numerischen Stimmen.
- **Spanne:** kleinster bis größter Wert; ab zwei numerischen Stimmen.
- **Konsens:** mindestens zwei Personen haben abgestimmt und alle haben dieselbe Zahl gewählt. Eine Enthaltung (beim Aufdecken keine Karte gewählt), eine Spezialkarte, das Fragezeichen oder Infinity bedeutet: kein Konsens.

Eine Runde nur mit Spezialkarten hat keine numerische Statistik und keinen Konsens. Eine einzelne numerische Stimme ist nie ein Konsens, ebenso wenig eine Zahl zusammen mit einer Enthaltung oder einer Spezialkarte.

Nach dem Aufdecken kann ein dezenter Rahmen eine Schätzung kennzeichnen, die am weitesten vom Durchschnitt entfernt liegt. Nur numerische Stimmen zählen. Geprüft wird ab drei numerischen Stimmen. Eine eindeutig am weitesten entfernte Schätzung wird markiert; mehrere gleich weit entfernte Schätzungen erst ab fünf numerischen Stimmen. Gleiche Stimmen erhalten keine Markierung. Sie ist eine Gesprächshilfe, kein Qualitätsurteil.

## Rollen und Berechtigungen

Der Host kann Karten aufdecken, eine neue Runde starten, Raumoptionen und Schätzthema verwalten und den Raum für alle schließen. Über das Personensymbol (mit dem kleinen Pfeil) einer anderen berechtigten Person öffnet der Host ein Menü, um die Host-Rolle zu übertragen, den Zuschauerstatus umschalten oder die Person entfernen. Der Server autorisiert diese Aktionen; Gäste und Zuschauende erhalten keine Host-Aktionen, unzulässige Selbstaktionen werden nicht angeboten.

Aktiv Teilnehmende können abstimmen. Zuschauende verfolgen die Runde ohne Stimme und können im eigenen Menü „Mitschätzen“ aktivieren. Auch der Host kann ihren Status ändern. Der Status bleibt bei Wiederverbindung mit derselben bestehenden Teilnehmeridentität erhalten.

Wenn der Host tatsächlich geht oder nicht zurückkehrt, kann die Rolle gemäß Raum-Lifecycle weitergegeben werden. Eine frühere Host-Person erhält sie bei späterer Rückkehr nicht automatisch zurück.

## Historie der Runden

Jedes Aufdecken fügt der Historie einen Eintrag hinzu: Thema, optionaler Link, Durchschnitt, Median, Spanne, Verteilung, wie viele der Stimmberechtigten abgestimmt haben und ob es ein Konsens war. Sie enthält nie Namen oder Einzelstimmen. Alle im Raum können sie lesen; nur der Host kann sie exportieren.

- Wird dasselbe Thema mit demselben Link erneut aufgedeckt (z. B. nach einer klärenden Diskussion), wird dieser Eintrag überschrieben und die Schätzrunden werden mitgezählt. Ein geänderter Themen-Text oder Link beginnt einen neuen Eintrag. Runden ohne Thema sind immer eigene Einträge.
- Der Eintrag wird einmal beim Aufdecken geschrieben und danach nicht mehr verändert; der Eintrag der aktuellen Runde ist bis zur nächsten Runde als „live“ markiert.
- Die Historie behält die letzten 100 Runden. Der Host kann die Aufzeichnung ausschalten („Historie merken“); bestehende Einträge bleiben.
- **Export (Host):** CSV (Semikolon, UTF-8, Dezimalzeichen nach Oberflächensprache) oder JSON. Der Export enthält zusätzlich den Zeitpunkt des Aufdeckens.

**Wird die Historie dauerhaft gespeichert?** In einem temporären Raum nicht: Sie liegt nur im Speicher des Servers und ist weg, wenn der Host den Raum schließt, 48 Stunden nachdem zuletzt jemand im Raum war oder wenn der Server neu startet. Vorher exportieren. Ein dauerhafter Raum (nur wenn die Funktion auf dem Server eingeschaltet ist) behält die Historie zwischen den Treffen.

## Verbindung, Rückkehr und Raumdaten

Die App synchronisiert über WebSocket und versucht nach kurzen Unterbrechungen automatisch, die Verbindung wiederherzustellen. Refresh, Zurück-Navigation oder erneutes Öffnen im selben Browser können dieselbe Teilnahme einschließlich Stimme und Zuschauerstatus wiederherstellen. Dafür speichert der Browser einen raumbezogenen Wiederherstellungsnachweis; der Anzeigename allein genügt nicht.

Wenn dauerhafte Browserspeicherung blockiert ist, zeigt die App einen Hinweis und die Wiederherstellung kann auf den aktuellen Tab oder Seitenaufruf begrenzt sein. Nach „Raum verlassen“, Entfernen durch den Host oder Schließen des Raums ist der alte Nachweis ungültig. Auch ein Server-Deployment kann laufende Räume unterbrechen und einen neuen Beitritt erfordern.

Lebensdauer und Wiederherstellbarkeit eines Raums hängen von der Serverkonfiguration ab. Der Server kann Raum-Snapshots persistent speichern; eine bestimmte Aufbewahrungszeit ist damit nicht garantiert. Planning Poker ersetzt kein dauerhaftes Ticket- oder Ergebnisarchiv.

Auf öffentlichen Seiten kann im selben Browser-Tab ein „Zurück zu Raum“-Link erscheinen, solange eine gültige Rückkehr gespeichert ist (auf der Über-Seite auch über dem abschließenden Aufruf). „Raum verlassen“ beendet nur die eigene Teilnahme. „Raum für alle schließen“ beendet als Host-Aktion die Sitzung für alle.

## Bildschirm anlassen (Handy und Tablet)

In einem Raum bleibt der Bildschirm von Handys und Tablets an, damit das Gerät während der Schätzung nicht sperrt. Nach 20 Minuten ohne Aktivität im Raum darf er wieder ausgehen. Im Menü lässt sich das unter „Persönliche Funktionen“ mit „Bildschirm anlassen“ ausschalten; der Browser merkt sich die Wahl. Der Schalter erscheint nur, wenn der Browser die Funktion unterstützt (iPhone ab iOS 16.4). Im Stromsparmodus kann das Gerät sie ablehnen, das Menü zeigt das an.

## Tastaturbedienung

Es gibt keine globalen Ziffern-, Reveal- oder Reset-Tastenkürzel.

- Buttons und Karten: Fokus mit `Tab`, Auslösen mit `Enter` oder `Leertaste`.
- Menüs: `Escape` schließt; das Teilnehmeraktionsmenü unterstützt zusätzlich Pfeiltasten, `Pos1` und `Ende`.
- Schätzthema bearbeiten: `Enter` speichert, `Escape` bricht ab.

## Fehlerbehebung

- **Karte nicht auswählbar:** Zuschauerstatus und Verbindung prüfen; nach dem Aufdecken die nächste Runde abwarten.
- **Änderungen fehlen:** Raum-ID prüfen, automatische Wiederverbindung abwarten oder neu laden. Proxies/Firewalls können WebSocket blockieren.
- **Name bereits in Verwendung:** Anzeigenamen allein sind keine Identität. Bestehende Einladung und Browsersitzung nutzen oder einen eindeutigen Namen wählen.
- **Teilnahme kann nicht fortgesetzt werden:** Über die Einladung bewusst neu beitreten. Ein alter oder in einem anderen Raum ausgestellter Wiederherstellungsnachweis kann nicht übernommen werden.

## Beispielrunde

Ein Team öffnet einen Raum, trägt eine User Story als Schätzthema ein und wählt Fibonacci (Scrum Basic). Alle aktiv Teilnehmenden wählen verdeckt; eine zuschauende Person verfolgt die Runde ohne Stimme. Nach dem Aufdecken bespricht das Team unterschiedliche Werte und startet eine neue Runde. Ergebnisse werden bei Bedarf im zuständigen Ticketsystem festgehalten.

## Glossar

| Begriff | Bedeutung |
|---|---|
| Story Points | teambezogene relative Größe, keine feste Zeiteinheit |
| Host | Person mit Steuerungs- und Verwaltungsrechten im Raum |
| Zuschauerstatus | Teilnahme ohne eigene Abstimmung |
| Konsens | mindestens zwei Personen, alle mit derselben Zahl, keine Enthaltung und keine Spezialkarte |
| Spezialkarte | bewusst gewähltes, nicht numerisches Signal für Gesprächsbedarf |

## Hilfe und Links

- [Anwendung](https://planning-poker.at/)
- [Quellcode und Issues](https://github.com/nox-vobiscum/planning-poker)
- [Dokumentationsübersicht](INDEX.md)

Stand: Oktober 2026
