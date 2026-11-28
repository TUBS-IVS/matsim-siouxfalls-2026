# Gemeinsame Freigabe für PT-Opt und Sioux Falls Cable Car

Der Bestätigungsvermerk in der Basisveröffentlichung nennt die zwei gemeinsam geprüften Anwendungscommits,
den Basistag, den Basiscommit und die SHA-256 der Gleichgewichtspläne. Vergleichsläufe können diese
Commits auch dann verwenden, wenn sich einer der Anwendungsbranches inzwischen weiterbewegt hat.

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
Jobs müssen erfolgreich abgeschlossen sein.

| Verbraucher | Build | Fachjob und Nachweis |
| --- | --- | --- |
| PT-Opt | `PT-Opt build and tests` | `PT-Opt feeder evaluation` führt Referenz und Kandidat durch den normalen Experimentpfad bis zum Bewertungsergebnis und prüft die gemeinsame Basis. |
| Sioux Falls Cable Car | `build` | `siouxfalls-smoke` prüft die L1-Fahrgast- und Tarifereignisse. Die C-Prüfungen für L1 und die Referenz ohne Seilbahn gehören in die verbindliche CI. |

Ein ausstehender Lauf wird bis zu 45 Minuten lang abgefragt. Ein roter Lauf, ein übersprungener Fachjob
oder ein abweichender SHA verhindert die Mergefreigabe. Nach einer Korrektur lässt sich der Workflow mit
dem jüngsten stabilen Tag erneut starten.

## Merge und Bestätigung

Vor jeder Mergeanforderung prüft F3 erneut das jüngste veröffentlichte stabile Release einschließlich
Tag-Auflösung und Asset-Prüfsumme sowie beide Anwendungsstände und CI-Ergebnisse. Der Merge erfolgt über
den PR mit dem erwarteten Kopf-SHA. Eine zwischenzeitliche Änderung dieses Kopfes kann GitHub damit
beim Merge zurückweisen. F3 wartet zusätzlich, bis GitHub beide offenen PRs als konfliktfrei und
mergefähig meldet und alle erforderlichen Freigaben vorliegen.
[GitHub-API für den PR-Merge](https://docs.github.com/en/rest/pulls/pulls#merge-a-pull-request)

Nach jedem Merge liest der Koordinator den Zielbranch und prüft mit `git ls-tree` den tatsächlich
gelandeten Gitlink. Bricht er nach dem ersten Merge ab, erkennt der Wiederanlauf diesen Stand und
führt den ausstehenden PR weiter. Die verbleibende Race Condition zwischen unabhängigen GitHub-Repositories
erlaubt vorübergehend verschiedene Stände. Für einen soeben gemergten PR prüft F3 zusätzlich, dass der
gelandete Git-Baum dem erfolgreich getesteten PR-Kopf entspricht. Erst danach erhält der Abschlussjob
das Commitpaar. Er prüft die Zielbranches, beide Gitlinks und die Basisrevision
erneut. In der vorhandenen Releasebeschreibung ersetzt er nur den markierten Abschnitt. Eine identische
Bestätigung löst keinen Schreibzugriff aus.

## Übergabe an F4 und F5

`coordinate` ist mit einer konstant falschen Jobbedingung deaktiviert. `confirm` hängt vom Erfolg
dieses Jobs ab. F4 richtet `CONSUMER_APP_ID` und `CONSUMER_APP_PRIVATE_KEY` für einen kurzlebigen
Installationstoken ein, begrenzt auf die beiden Anwendungen. Der Token braucht dort Schreibzugriff auf
Inhalte und PRs sowie Lesezugriff auf Actions. Die Basis wird in diesem Job mit dem lesenden
Workflowtoken abgefragt. Nur der Abschlussjob fordert Schreibzugriff auf die Basis an. Für seinen
Git-Zugriff auf die Verbraucher verwendet er den lesenden `CONSUMER_READ_TOKEN` aus F2.
Die privaten Submodule der Anwendungs-CI verwenden deren eigene Lesezugänge.

Vor dem Freischalten bestätigt F5 die tatsächlichen Jobnamen auf den Zielbranches, verlangt die
Fach- und Buildchecks im Branchschutz und klärt die vorgeschriebenen Reviews sowie die Zulässigkeit
von PR-Mergecommits ohne Regelumgehung. Bei vorgeschriebener Freigabe muss diese am PR vorliegen.
Die Entscheidung zum Aktivieren des Koordinators erfolgt nach dem gemeinsamen Integrationsnachweis für C und D.

Die lokalen Proben laufen mit `python -m pytest scripts/test_update_consumers.py scripts/test_coordinate_consumers.py -q`.
Sie verwenden temporäre Testbranches, Git-Dateitransport und ein GitHub-API-Double.
