# Deployment

Frontend und Backend werden als Images veröffentlicht. Die Develop-VM zieht sie mit [Watchtower](https://github.com/nicholas-fedor/watchtower). Staging und Produktion warten auf den produktionsreifen Compose-Stack.

## Images

| Image | Registry |
| --- | --- |
| Frontend | `ghcr.io/sybit-education/seezeit-portal-frontend` |
| Backend | `ghcr.io/sybit-education/seezeit-portal-backend` |

[`.github/workflows/publish.yml`](../.github/workflows/publish.yml) baut beide Images, wenn ein Merge `backend/`, `frontend/`, `infrastructure/` oder den Workflow selbst ändert:

| Auslöser | Tags |
| --- | --- |
| Merge nach `develop` | `develop` |
| Merge nach `staging` | `staging` |
| GitHub Release `v*` (kein Pre-Release) | Versionstag, zum Beispiel `v1.2.0`, und `latest` |
| Pre-Release `v*` | nur der Versionstag |
| Push nach `main` | nichts |

`develop`, `staging` und `main` verlangen einen Merge Request mit grünem Check `CI`. Ein roter Test wird nicht veröffentlicht. `latest` ist nur der Alias des aktuellen Release. Die Produktion hängt nicht daran.

[`.github/workflows/rebuild-release.yml`](../.github/workflows/rebuild-release.yml) baut montags um 04:00 UTC das neueste veröffentlichte `v*`-Release erneut und schiebt denselben Versionstag plus `latest`. Der Git-Tag bleibt liegen. Ohne Release endet der Lauf erfolgreich. Der Zeitplan läuft erst, wenn die Datei auf `main` liegt. Manuell starten geht über *Run workflow*.

## VM einrichten

Jede VM bekommt dieselben Pakete. Docker und Compose v2 installieren und den Benutzer in die Gruppe `docker` aufnehmen:

```bash
sudo apt-get update
sudo apt-get install -y docker.io docker-compose-v2 docker-buildx
sudo usermod -aG docker "$USER"
```

Danach neu anmelden, damit die Gruppe gilt. `docker compose version` muss eine v2-Version ausgeben. Ohne dieses Plugin liest `docker` die Option `-f` selbst und bricht ab.

Docker Compose ist der Start. Host-Dateien und Host-Verzeichnisse hängen mit der Option `:z`, damit Podman sie unter SELinux lesen und schreiben darf. Docker ignoriert `:z`. Der Docker-Socket bleibt ohne diese Option. `podman compose` mit denselben Argumenten ist die Alternative, wenn Podman ausdrücklich verlangt ist oder Docker nicht nutzbar ist, weil es nicht installiert ist oder der Benutzer nicht in der Gruppe `docker` ist.

## Develop-VM

Die VM steht im Hochschulnetz, nicht im öffentlichen Internet. Ports 80 und 8080 bleiben auf das VPN beschränkt.

Nach grünem Publish auf `develop`:

```bash
git clone https://github.com/Sybit-Education/AUME2026.git
cd AUME2026
git switch develop
docker compose -f infrastructure/compose.develop.yaml up -d
```

Ohne `infrastructure/develop-vm.env` setzt Watchtower keine Notification-URL und ruft GitHub nicht auf. Image-Updates laufen trotzdem. Die Vorlage und das Benachrichtigungs-Template liegen schon im Repository.

Erst wenn das Dispatch-Token freigegeben ist, die Vorlage kopieren, `TOKEN` ersetzen und den Stack neu starten:

```bash
cp infrastructure/develop-vm.env.example infrastructure/develop-vm.env
docker compose -f infrastructure/compose.develop.yaml up -d
```

Das Token gilt nur für dieses Repository, Berechtigung Contents: Read and write. Die Datei bleibt auf der VM. Danach sendet Watchtower `repository_dispatch` mit `develop-deployed`, sobald ein beobachteter Container ein neues Image läuft. Ein abgelehnter Aufruf stoppt das Update nicht. Es gibt keinen Abruf der Seiten-URL. [`.github/workflows/watchtower.yml`](../.github/workflows/watchtower.yml) nimmt den Aufruf an und muss dafür auf `main` liegen. Der Job `confirm` in `publish.yml` ist auskommentiert, bis das Token freigegeben ist. Ein Lauf ohne Image-Wechsel sendet keinen Aufruf.

[`infrastructure/compose.develop.yaml`](../infrastructure/compose.develop.yaml) startet Frontend, Backend und `nickfedor/watchtower:1.24.2`. Das Backend läuft mit `SPRING_PROFILES_ACTIVE=dev`. Die Sample-Daten kommen aus diesem Profil. Die H2-Datei liegt auf der VM unter `devdata/db`. Der Backend-Container löscht sie bei jedem Start, damit ein neu gezogenes Image seine Sample-Daten neu anlegt. Der lokale Dev-Server mit `./mvnw` lässt die eigene Datei stehen. Keycloak, PostgreSQL und SeaweedFS laufen hier nicht. Anhänge bleiben im gemounteten Verzeichnis `devdata/uploads`. Die Anmeldung ist der Dev-Login.

Prüfung: `http://<vm>/` und `http://<vm>/api/auth/config`. Die Config-Antwort ist `{"mode":"dev"}`. Anmeldung über das Dropdown als `student`, `caretaker`, `caretaker2` oder `clerk`.

Watchtower ersetzt nur Container mit dem Label `com.centurylinklabs.watchtower.enable=true`, etwa alle fünf Minuten nach einem neuen `develop`-Digest. Eine Änderung an der Compose-Datei braucht auf der VM `git pull` und dasselbe `up -d`. Sofort ziehen:

```bash
docker compose -f infrastructure/compose.develop.yaml run --rm watchtower --run-once
```

Öffentliche Packages brauchen kein Login. Schlägt der Pull fehl, auf der VM `docker login ghcr.io` mit einem Token `read:packages` ausführen und `~/.docker/config.json` in Watchtower nach `/config.json` mounten. Das Token bleibt außerhalb von Git.

## Stack lokal bauen

Die VM-Dateien ziehen nur Images. [`infrastructure/compose.localbuild.yaml`](../infrastructure/compose.localbuild.yaml) baut Frontend und Backend aus diesem Checkout und lässt Watchtower aus. PostgreSQL, Keycloak und SeaweedFS verwenden die Images aus `compose.prod.yaml`. Der VM-Befehl ändert sich dadurch nicht. Der Start ist `docker compose`.

```bash
docker compose \
  -f infrastructure/compose.develop.yaml \
  -f infrastructure/compose.localbuild.yaml \
  --profile localbuild up --build --remove-orphans
```

```bash
docker compose \
  -f infrastructure/compose.prod.yaml \
  -f infrastructure/compose.localbuild.yaml \
  -f infrastructure/compose.keycloak-local.yaml \
  --profile localbuild up --build --remove-orphans
```

[`infrastructure/compose.keycloak-local.yaml`](../infrastructure/compose.keycloak-local.yaml) veröffentlicht Keycloak auf Port 8081. Die Develop-Datei hat diesen Dienst nicht, deshalb gilt die Datei nur für diesen Befehl.

Der Prozess bleibt im Vordergrund. Beim Beenden der Shell hält Compose die Container an. `--remove-orphans` entfernt Container, die in den Compose-Dateien nicht mehr vorkommen.

`SEEZEIT_HTTP_PORT` gilt nur für diesen Build und steht sonst auf 80. Eine Herkunft, die das Realm nicht erlaubt, lehnt Keycloak beim Token-Aufruf ab, und das Formular meldet, das Backend sei nicht erreichbar.

`podman compose` mit demselben Befehl ist die Alternative, wenn Podman ausdrücklich verlangt ist oder Docker nicht nutzbar ist, weil es nicht installiert ist oder der Benutzer nicht in der Gruppe `docker` ist. Rootless kann Port 80 nicht binden; dann `SEEZEIT_HTTP_PORT=8090` davorsetzen. Alternativ steht `SEEZEIT_HTTP_PORT=8090` in `infrastructure/.env`. Die Datei wird nicht eingecheckt. Das Realm erlaubt `http://localhost:8090` und `http://127.0.0.1:8090`.

## Staging und Produktion

Beide VMs nutzen [`infrastructure/compose.prod.yaml`](../infrastructure/compose.prod.yaml). Der Stack umfasst PostgreSQL, SeaweedFS mit privatem Datenvolume, Keycloak und Watchtower. Der Initialisierungsdienst erzeugt den Zugang zur Anhangsablage vor dem Start von SeaweedFS. Es gibt keine Sample-WGs und keinen Dev-Login. Angelegt werden die vier Testnutzer `student`, `clerk`, `caretaker` und `caretaker2`, dazu die fünf öffentlichen Wohnanlagen Sonnenbühl West I, Sonnenbühl West II, Sonnenbühl Ost Hochhaus, Sonnenbühl Ost Gruppenhäuser und Jungerhalde. Die Testnutzer hängen an Sonnenbühl West I. Keycloak-Anmeldenamen sind `student`, `sachbearbeiter`, `objektbetreuer` und `objektbetreuer2`. Die Datenbank veröffentlicht keinen Port. Das Frontend-Image ist Caddy. Es liefert die Oberfläche aus und leitet `/api/` an das Backend. Auf Staging und Produktion sind nur Port 80 und 443 offen. Dort gehen `/realms/`, `/resources/`, `/admin/` und `/js/` an Keycloak, und der Browser bleibt auf derselben Herkunft. Port 80 leitet nicht auf 443 um. Die Develop-VM veröffentlicht nur Port 80. Der lokale Build veröffentlicht den Frontend-Port aus `SEEZEIT_HTTP_PORT` und Keycloak weiter auf 8081.

`SEEZEIT_TAG` steht in `compose.prod.yaml` sonst auf `staging`. Auf der Produktions-VM muss der Tag in `infrastructure/.env` stehen, sonst läuft dort dasselbe Image wie auf Staging. Die Datei liegt neben der Compose-Datei. Vorlage: [`infrastructure/.env.example`](../infrastructure/.env.example).

Staging, nachdem der Merge nach `staging` die Images `:staging` veröffentlicht hat:

```bash
git clone https://github.com/Sybit-Education/AUME2026.git
cd AUME2026
git switch staging
```

`infrastructure/.env` mindestens:

```bash
SEEZEIT_TAG=staging
KEYCLOAK_URL=http://staging-seezeit-portal.in.htwg-konstanz.de
KEYCLOAK_ISSUER_URI=http://staging-seezeit-portal.in.htwg-konstanz.de/realms/seezeit
KEYCLOAK_JWK_SET_URI=http://keycloak:8080/realms/seezeit/protocol/openid-connect/certs
```

`KEYCLOAK_URL` ist die Adresse, die der Browser für den Token-Endpunkt aufruft, ohne eigenen Keycloak-Port. Sie muss dasselbe Schema tragen wie die geöffnete Seite, `http://` oder `https://`. `KEYCLOAK_ISSUER_URI` muss dieselbe Herkunft tragen, weil Keycloak sie in den Token schreibt. `KEYCLOAK_JWK_SET_URI` bleibt die Adresse im Compose-Netz. Port 443 nutzt das interne Zertifikat von Caddy. Port 80 bleibt HTTP und leitet nicht auf 443 um. Danach:

```bash
docker compose -f infrastructure/compose.prod.yaml up -d
```

Der Realm erlaubt die Seiten `http://seezeit-portal.in.htwg-konstanz.de`, `https://seezeit-portal.in.htwg-konstanz.de`, `http://staging-seezeit-portal.in.htwg-konstanz.de` und `https://staging-seezeit-portal.in.htwg-konstanz.de`, dazu die lokalen Herkünfte. Keycloak übernimmt die Datei beim ersten Import. Ein späteres Ändern ersetzt einen schon importierten Realm nicht; dafür den Keycloak-Container neu anlegen. Keycloak speichert seinen Datenstand nur im Container, nicht in einem Volume.

Ein Push nach `main` veröffentlicht kein Image. Ein GitHub-Release mit Tag `v*` veröffentlicht den Versionstag. Ein Pre-Release, also der RC, veröffentlicht nur diesen Tag und nicht `latest`. Die Produktion setzt `SEEZEIT_TAG` auf genau diesen Tag, zum Beispiel `v1.2.0-rc.1`, und `KEYCLOAK_URL` auf `http://seezeit-portal.in.htwg-konstanz.de`. Watchtower zieht einen neuen Digest desselben Tags, wechselt den Tag aber nicht. Der Sprung von `v1.2.0-rc.1` auf `v1.2.0` ist eine Änderung von `SEEZEIT_TAG` in `infrastructure/.env` und ein erneutes `up -d`. Der wöchentliche Rebuild baut nur das neueste Release, das kein Pre-Release ist. Ein RC bleibt deshalb auf dem Digest, mit dem er veröffentlicht wurde.

## Private Anhangsablage

Die Speicherabstraktion `AttachmentStorage` trennt Anhangsbytes von Metadaten und Berechtigungen. Das Profil `dev` verwendet `FileAttachmentStorage` unter `devdata/uploads` (auf der Develop-/Test-VM `/devdata/uploads`). Das Profil `prod` verwendet `S3AttachmentStorage` mit SeaweedFS. Wenn beide Profile aktiv sind, verwendet die Anwendung S3.

PostgreSQL speichert den UUID-Schlüssel, Content-Type, Größe, hochladende Person und die fachlichen Beziehungen. Die Bytes liegen im privaten Bucket `seezeit-attachments` im Volume `seaweed-data`. Downloads laufen über die autorisierten Backend-Endpunkte. Die bestehenden Prüfungen für Eigentum, Zuständigkeit und Sichtbarkeit gelten weiter.

Compose zieht das gepinnte SeaweedFS-Image. `weed mini` legt den Bucket beim Start an und bindet seine Dienste an Loopback. Der interne Caddy-Proxy teilt sich den Netzwerk-Namensraum mit SeaweedFS und macht nur den S3-Endpunkt auf Port 8333 im separaten Speichernetz erreichbar. Das Backend ist mit diesem Netz verbunden. SeaweedFS und der Proxy veröffentlichen keine Host-Ports. Diese Trennung hält auch Filer und WebDAV vom Netzwerk fern.

### Konfiguration

Beim ersten `docker compose up` erzeugt `attachment-secret-init` einen Schlüssel aus 32 Bytes von `/dev/urandom`. Der Schlüssel liegt mit Dateirechten `0600` im persistenten Volume `attachment-secret` und bleibt bei späteren Starts erhalten. SeaweedFS und das Backend lesen ihn aus dem schreibgeschützt eingebundenen Volume. Der Zugang erlaubt Lesen, Schreiben, Löschen und Auflisten im Anhangs-Bucket. Spring Boot liest die Datei über `configtree:`. Docker- und Host-Administratoren können die Datei lesen.

Außerhalb von Compose konfiguriert das Backend den privaten Store über `S3_ENDPOINT`, `S3_BUCKET`, `S3_REGION`, `S3_ACCESS_KEY` und `S3_SECRET_KEY`. In Compose gelten `http://seaweedfs:8333`, `seezeit-attachments`, `us-east-1` und `seezeit-backend`.

### Prod-Stack lokal prüfen

Einen eigenen Compose-Projektnamen und eigene Zugangsdaten verwenden, damit der Test keine laufende VM oder andere lokale Daten berührt. Die folgenden Schritte beginnen im Repository-Root; die Umgebungsdatei wird nicht eingecheckt. Eine geeignete lokale Datei auf Basis von `infrastructure/.env.example` erstellen und darin zusätzlich setzen:

```dotenv
SEEZEIT_PROJECT=aume-seaweed-check
SEEZEIT_TAG=local-seaweed-check
SEEZEIT_HTTP_PORT=8090
KEYCLOAK_URL=http://localhost:8090
KEYCLOAK_ISSUER_URI=http://localhost:8090/realms/seezeit
# Der Zugang zur Anhangsablage entsteht beim ersten Start.
```

In den folgenden Befehlen ist `infrastructure/.env` diese lokale Testdatei. Für eine andere Datei den Pfad jeweils ersetzen. Docker Compose mit Buildx und Python 3 müssen installiert sein. Unter PowerShell die Docker-Befehle in eine Zeile schreiben und bei Bedarf `python` statt `python3` verwenden.

```bash
docker compose --env-file infrastructure/.env \
  -f infrastructure/compose.prod.yaml \
  -f infrastructure/compose.localbuild.yaml \
  --profile localbuild config --quiet

docker compose --env-file infrastructure/.env \
  -f infrastructure/compose.prod.yaml \
  -f infrastructure/compose.localbuild.yaml \
  --profile localbuild up --build -d

python3 infrastructure/checks/prod_storage.py --env-file infrastructure/.env \
  --base-url http://localhost:8090 --restart
```

Über Port 8090 gehen auch die Keycloak-Anfragen an Caddy; ein zusätzlicher Keycloak-Host-Port ist für diesen Check nicht erforderlich. Der Check verwendet die lokalen Testkonten aus dem importierten Realm, lädt eine Datei im Profil `prod` hoch und prüft:

- Download mit dem hochladenden Konto liefert unveränderte Bytes.
- Fremdes Konto bekommt `404`; anonyme Uploads und Downloads bekommen `401`.
- Metadaten und UUID-Schlüssel stehen in PostgreSQL, der Schlüssel wird nicht in der Upload-Antwort veröffentlicht.
- Ein Netzwerk-Container erhält ohne Zugangsdaten am S3-Endpunkt `403` und erreicht die geprüften internen Ports von SeaweedFS nicht.
- SeaweedFS und S3-Proxy veröffentlichen keine Host-Ports.
- Das Prod-Backend hat kein Dateisystem-Upload-Volume.

Der Check erzeugt einen Anhang und ist ausschließlich für einen isolierten lokalen Teststack vorgesehen. Er verändert keine Berechtigungen. Bei einem eigenen Docker-Kontext kann `--context <name>` an das Python-Skript übergeben werden. Mit `--restart` startet der Check zusätzlich SeaweedFS, den S3-Proxy und das Backend neu und liest denselben Anhang erneut; so wird die Persistenz des zusammengehörigen Datenstands geprüft. Mit `down` bleiben die Volumes erhalten:

```bash
docker compose --env-file infrastructure/.env \
  -f infrastructure/compose.prod.yaml \
  -f infrastructure/compose.localbuild.yaml \
  --profile localbuild down
```

### Bestehende Dateien und Sicherungen

Vor der Umstellung vorhandene Dateien aus der bisherigen lokalen Ablage oder einem MinIO-Teststack unter denselben UUID-Schlüsseln in den SeaweedFS-Bucket kopieren. Danach Bytes und PostgreSQL-Metadaten abgleichen. Die bisherige Ablage bis zur bestätigten Übernahme behalten.

PostgreSQL, `seaweed-data` und `attachment-secret` als zusammengehörigen Datenstand sichern und wiederherstellen. `docker compose down` behält die Volumes. `down -v` löscht sie. Objekt- und Datenbankoperationen bilden keine gemeinsame Transaktion; eine fehlgeschlagene Metadatenspeicherung versucht, das neu geschriebene Objekt zu löschen. Bei Ausfällen oder späterem Transaktions-Rollback können verwaiste Objekte entstehen und müssen bei der Betriebsplanung berücksichtigt werden. Ein Umbenennen oder Leeren des Buckets ersetzt keine Datenmigration.
