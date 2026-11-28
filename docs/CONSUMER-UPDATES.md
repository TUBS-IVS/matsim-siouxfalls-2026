# Gemeinsame Freigabe für PT-Opt und Sioux Falls Cable Car

Der Bestätigungsvermerk in der Basisveröffentlichung nennt die zwei gemeinsam geprüften Anwendungscommits,
den Basistag, den Basiscommit und die SHA-256 der Gleichgewichtspläne. Vergleichsläufe können diese
Commits auch dann verwenden, wenn sich einer der Anwendungsbranches inzwischen weiterbewegt hat.

## Lokale Prüfung unter Windows

Im Basisrepo mit Python ab 3.11, Git und `gh` ausführen. Git und `gh` verwenden die
vorhandenen Lesezugänge für die privaten Repos. Für eine optionale Anmeldeaufgabe genügt
der erste Aufruf mit absoluten Pfaden zu `python.exe` und zum Skript im Basisrepo.

```powershell
python .\scripts\local_consumer_updates.py
python .\scripts\local_consumer_updates.py --prepare .\consumer-proposals
```

Die Prüfung löst den Tag des jüngsten veröffentlichten stabilen Releases bis zum vollständigen
Commit auf. Sie lädt `SHA256SUMS`, vergleicht den darin angegebenen Hash der Gleichgewichtspläne
mit dem Hash aus den GitHub-Assetmetadaten und liest die Gitlinks am jeweiligen aktuellen
Standardbranch-Commit von PT-Opt und Cable Car. Die kompakte Ausgabe nennt das Release,
den Prüfmodus und pro Anwendung Standardbranch, Anwendungscommit und Gitlink.

| Exitcode | Ausgabe und Bedeutung |
| --- | --- |
| `0` | `UP_TO_DATE`. Beide Gitlinks zeigen auf den Releasecommit. |
| `3` | `UPDATE_AVAILABLE` im Lesemodus oder `PATCHES_PREPARED` nach lokaler Vorbereitung. Die Zeilen mit `UPDATE` nennen die betroffenen Anwendungen. |
| `1` | `ERROR`. Die Abfrage, Prüfung oder Vorbereitung ist fehlgeschlagen. |
| `2` | Ungültiger Kommandozeilenaufruf. |

Bei einer Abweichung lädt `--prepare` die gesamte Plandatei und prüft deren SHA-256.
Anschließend enthält das neu angelegte Ausgabeverzeichnis für jede abweichende Anwendung
ein Verzeichnis `base-update-<repository>` mit `gitlink.patch` und `target.json`.
Zum Prüfen im Anwendungsrepo den in `target.json` genannten `base_commit` auschecken,
mit `git rev-parse HEAD` bestätigen und `git apply --cached --check <Pfad-zum-Patch>`
bei sauberem Index ausführen. Bei einem inzwischen geänderten Standardbranch die Vorschläge
neu erzeugen. Die CLI liest von GitHub und schreibt die Vorschläge ausschließlich lokal.
Für den Merge gelten die unten dokumentierten Prüfungen.

## Übergabe von der Vorbereitung an F3

Der Workflow serialisiert Veröffentlichungen und manuelle Wiederanläufe in einer gemeinsamen Warteschlange.
Der Koordinator liest `needs.resolve.outputs.revision` und beide Artefakte
`base-update-<repository>` desselben Workflowlaufs. Für jeden Verbraucher prüft er `target.json` gegen
die gemeinsame Revision, den angegebenen Anwendungscommit, dessen Submodulkonfiguration und bisherigen
Gitlink. Er erzeugt den erwarteten Diff mit Git erneut und vergleicht ihn byteweise mit `gitlink.patch`.
Bei bereits passendem Verweis muss der Patch leer sein.

Für einen nötigen Wechsel dient `base-update/<tag>` als PR-Branch im jeweiligen Anwendungsrepo.
Der PR enthält beide Basiscommits und den Link zum Release. Ein Wiederanlauf verwendet den offenen PR.
Bewegt sich der Zielbranch während der Prüfung, braucht der Lauf frische Vorschläge. Ein passender
Anwendungsstand wird direkt auf seinem Zielbranch geprüft, auch wenn der andere Verbraucher noch einen PR hat.

## Schnittstelle zu D5 und zur Cable-Car-CI

Beide Verbraucher führen ihre `.github/workflows/ci.yml` für PRs gegen ihren Zielbranch und bei Pushes
auf den Zielbranch aus. F3 fragt für einen offenen PR den neuesten `pull_request`-Lauf zum aktuellen
Kopf-SHA und Branch ab und gleicht PR-Nummer, Kopf und Zielstand ab. Ein passender Zielbranch ohne PR
braucht einen erfolgreichen `push`-Lauf zu seinem aktuellen Commit. Der jeweilige Lauf und beide
Jobs aus demselben Laufversuch müssen erfolgreich abgeschlossen sein.

| Verbraucher | Build | Fachjob und Nachweis |
| --- | --- | --- |
| PT-Opt | `PT-Opt build and tests` | `PT-Opt feeder evaluation` führt Referenz und Kandidat durch den normalen Experimentpfad bis zum Bewertungsergebnis und prüft die gemeinsame Basis. |
| Sioux Falls Cable Car | `build` | `siouxfalls-smoke` prüft die L1-Fahrgast- und Tarifereignisse. Die C-Prüfungen für L1 und die Referenz ohne Seilbahn gehören in die verbindliche CI. |

Ein ausstehender Lauf wird bis zu 45 Minuten lang abgefragt. Braucht die CI länger, kann sie
den Lauf abschließen und ein manueller Wiederanlauf denselben PR und das Ergebnis übernehmen. Ein roter Lauf, ein übersprungener Fachjob
oder ein abweichender SHA verhindert die Mergefreigabe. Nach einer Korrektur lässt sich der Workflow mit
dem jüngsten stabilen Tag erneut starten.

## Merge und Bestätigung

Vor jeder Mergeanforderung prüft F3 erneut das jüngste veröffentlichte stabile Release einschließlich
Tag-Auflösung und Asset-Prüfsumme sowie beide Anwendungsstände und CI-Ergebnisse. Der Merge erfolgt über
den PR mit dem erwarteten Kopf-SHA. Eine zwischenzeitliche Änderung dieses Kopfes kann GitHub damit
beim Merge zurückweisen. Im Merge-Betrieb wartet der Koordinator, bis GitHub beide offenen PRs als vollständig mergefähig
meldet und alle erforderlichen Freigaben vorliegen. Dann fordert er die Merges einzeln und unmittelbar an.
Eine vorgemerkte GitHub-Auto-Merge-Anforderung würde unabhängig von der gemeinsamen Freigabe
weiterlaufen. GitHub bietet diese Vormerkung nur an, solange ein PR noch blockiert ist. Für die beiden
Update-PRs muss sie ausgeschaltet bleiben.
[GitHub-API für den PR-Merge](https://docs.github.com/en/rest/pulls/pulls#merge-a-pull-request) · [Voraussetzungen für vorgemerktes Auto-Merge](https://docs.github.com/en/pull-requests/how-tos/merge-and-close-pull-requests/automatically-merging-a-pull-request)

Nach jedem Merge liest der Koordinator den Zielbranch und prüft mit `git ls-tree` den tatsächlich
gelandeten Gitlink. Bricht er nach dem ersten Merge ab, erkennt der Wiederanlauf diesen Stand und
führt den ausstehenden PR weiter. Die verbleibende Race Condition zwischen unabhängigen GitHub-Repositories
erlaubt vorübergehend verschiedene Stände. Für einen soeben gemergten PR prüft F3 zusätzlich, dass der
gelandete Git-Baum dem erfolgreich getesteten PR-Kopf entspricht. Erst danach erhält der Abschlussjob
das Commitpaar. Er prüft die Zielbranches, beide Gitlinks und die Basisrevision
erneut. In der vorhandenen Releasebeschreibung ersetzt er nur den markierten Abschnitt. Eine identische
Bestätigung löst keinen Schreibzugriff aus.

## Zugangsdaten und Job-Rechte

| Zugang | Einsatz | Umfang |
| --- | --- | --- |
| Basis-`GITHUB_TOKEN` | Releaseauflösung, Vorbereitung und Koordination | `Contents: read` im Basisrepo |
| Basis-`GITHUB_TOKEN` | Abschlussjob `confirm` | `Contents: write` im Basisrepo für den Bestätigungsvermerk |
| GitHub-App-Installationstoken | Koordination | `Contents: write`, `Pull requests: write` und `Actions: read` in genau den beiden Verbraucherrepos. GitHub vergibt `Metadata: read` automatisch. |
| `CONSUMER_READ_TOKEN` | Vorschläge vorbereiten und gelandete Gitlinks im Abschlussjob nachprüfen | `Contents: read` in beiden privaten Verbraucherrepos |
| `SUBMODULES_TOKEN` in PT-Opt | Checkout am Gitlink und Download von Release-Assets | `Contents: read` für `TUBS-IVS/matsim-siouxfalls-2026` |
| `SUBMODULES_TOKEN` in Cable Car | Private Submodule auschecken | `Contents: read` für `TUBS-IVS/matsim-siouxfalls-2026` und `TUBS-IVS/matsim-cablecar` |

Die App-Installation wird auf `TUBS-IVS/matsim-siouxfalls-ptopt` und
`TUBS-IVS/matsim-siouxfalls-cablecar` begrenzt. Der Basisworkflow liest die App-ID aus der
Repositoryvariable `CONSUMER_APP_ID` und den privaten Schlüssel aus dem Actions-Secret
`CONSUMER_APP_PRIVATE_KEY` im Basisrepo. Nur `coordinate` fordert einen Installationstoken an.
Der Token läuft spätestens nach einer Stunde ab und wird am Jobende durch die Action widerrufen.
Beide Anwendungs-CIs verwenden ausschließlich ihre eigenen Lesezugänge. Die App pusht auf
`base-update/<tag>` und erstellt PRs, deren GitHub-Ereignisse die Anwendungs-CI starten.
[Scopes und Widerruf der App-Action](https://github.com/actions/create-github-app-token/tree/v2) ·
[GitHub zu App-Tokens in Actions](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/making-authenticated-api-requests-with-a-github-app-in-a-github-actions-workflow)

## Betriebsfreigabe

Die Repositoryvariable `CONSUMER_UPDATE_MODE` im Basisrepo steuert alle Jobs.
Fehlt sie oder enthält sie einen anderen Wert als `review` oder `merge`, läuft kein Job.

1. **Gemeinsame Ausgangsrevision prüfen.** Vor Freigabe der Integrations-PRs je
   `git ls-tree <Anwendungscommit> -- scenarios/siouxfalls-2026` ausführen. Für `v2026.2`
   müssen beide Ausgaben auf `0badf159c7f749d7cb7e4c8c930585dc52abc50c` zeigen.
   Die beiden integrierten Workflows müssen die oben stehenden Namen auf ihren Zielbranches führen.
2. **Die Betriebsverantwortlichen entscheiden über Tarif, Organisationsregeln und Freigaben.**
   Prüfen, ob der Tarif für die privaten Repos Branchschutz zulässt, ob die App
   installiert werden darf und ob Organisationsregeln oder CODEOWNERS menschliche Freigaben
   erzwingen. Bei vorgeschriebenem menschlichem Merge oder ungeklärter Freigaberegel bleibt
   der Betrieb in `review`. Entscheidet die Organisation, dass ein menschlich freigegebener
   PR durch den Koordinator gemergt werden darf, bleiben die Reviews verbindlich.
3. **Vor `merge` die effektiven Standardbranchregeln festlegen.** Für PT-Opt `master` und für
   Cable Car `main` PRs und jeweils genau die zwei oben genannten Mindestchecks verlangen,
   mit GitHub Actions als erwarteter Quelle und aktuellen PR-Branches. Weitere bestehende
   Pflichtchecks und Reviews gelten weiter. Für die App weder Bypass noch direkten Push auf
   den Standardbranch erlauben. Beide Repos müssen Merge-Commits zulassen. Die
   Repositoryoption `Allow auto-merge` kann ausgeschaltet bleiben. Eine verpflichtende Merge Queue
   oder lineare Historie erfordert eine andere Betriebsfreigabe und bleibt hier bei `review`.
   Der Koordinator prüft Standardbranch,
   Branchschutz und die Zulassung von Merge-Commits. Die konkreten Pflichtchecks und die
   effektiven Regeln müssen die Verantwortlichen separat kontrollieren.
   [GitHub zu geschützten Branches](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches)
4. **Vorhandene Zugänge prüfen.** Die zuständigen Personen prüfen, ob die App installiert ist
   und welche Lesezugänge den Umfang in der Tabelle bereits abdecken. Bestätigte Zugänge weiterverwenden
   und nur fehlende Rechte oder Zugangsdaten nach Genehmigung ergänzen.
   Die Basisworkflows für manuelle Läufe vom Standardbranch aus
   bereitstellen. Zugriff auf Änderungen an diesem Branch, an Release-Tags und an der
   Betriebsvariable auf die zuständigen Personen beschränken.
5. **Mit `review` beginnen.** Den Basisworkflow `Sioux Falls consumer updates` vom Standardbranch
   mit `tag=v2026.2` manuell starten. Wenn die Verbraucher bereits auf dem Ziel stehen, werden ihre
   Push-Läufe zum aktuellen Standardbranch-Commit geprüft. Andernfalls erstellt oder verwendet der
   Koordinator je einen PR und prüft beide CI-Läufe. `confirm` bleibt übersprungen. Für künftige
   Releases muss der getaggte Stand den Workflow enthalten. Für die erste Freigabe eines
   vorhandenen, älteren Tags dient der manuelle Start.
   [GitHub zum Release-Ereignis](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#release)
6. **`merge` gesondert freigeben.** Setzen und mit dem jüngsten stabilen Tag erneut starten.
   Die Standardbranches und den Bestätigungsvermerk erst nach erfolgreichem `confirm` als
   gemeinsames Ergebnis werten. Zum Anhalten den Wert entfernen und zusätzlich bereits aktive
   oder wartende Verteilungsläufe abbrechen. Offene Update-PRs bleiben sichtbar.

Die lokalen Proben laufen mit `python -m pytest scripts/test_update_consumers.py scripts/test_coordinate_consumers.py -q`.
Sie verwenden temporäre Testbranches, Git-Dateitransport und ein GitHub-API-Double.
