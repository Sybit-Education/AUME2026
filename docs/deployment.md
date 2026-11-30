# Deployment

Frontend und Backend werden als Images veröffentlicht. Die VMs ziehen sie mit [Watchtower](https://github.com/nicholas-fedor/watchtower).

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
| Push nach `main` | nichts |
| Pre-Release `v*` | nur der Versionstag |
| GitHub Release `v*` (kein Pre-Release) | Versionstag, zum Beispiel `v1.2.0`, und `latest` |

`develop`, `staging` und `main` verlangen einen Merge Request mit grünem Check `CI`. Ein roter Test wird nicht veröffentlicht. `latest` ist nur der Alias des aktuellen Release. Die Produktion hängt nicht daran.

[`.github/workflows/rebuild-release.yml`](../.github/workflows/rebuild-release.yml) baut montags um 04:00 UTC zwei Stände neu. Das neueste veröffentlichte `v*`-Release, das kein Pre-Release ist, wird erneut gebaut und auf denselben Versionstag plus `latest` geschoben. Der Git-Tag bleibt liegen. Zusätzlich wird der Branch `staging` gebaut und auf den Tag `staging` geschoben. `develop` bleibt außen vor. Fehlt ein Release oder der Branch, endet dieser Teil erfolgreich. Der Zeitplan läuft erst, wenn die Datei auf `main` liegt. Manuell starten geht über *Run workflow*.

Ein Feature läuft über die drei Branches. Feature-Teams mergen nach `develop`. Das Integrationsteam merged bei Feature Freeze nach `staging` und nach der Abnahme durch die POs nach `main` und auf das Prod-Deployment.

```mermaid
flowchart LR
  feature["Feature-Branch"]

  subgraph devCol [" "]
    direction TB
    develop["branch<br/>develop"]
    devImg["neues Image :develop<br/>gebaut und deployed"]
    develop --> devImg
  end

  subgraph stgCol [" "]
    direction TB
    staging["branch<br/>staging"]
    stgImg["neues Image :staging<br/>gebaut und deployed"]
    staging --> stgImg
  end

  subgraph mainCol [" "]
    direction TB
    mainBranch["branch<br/>main"]
  end

  subgraph prodCol [" "]
    direction TB
    prod["Release-Tag"]
    prodImg["neues Image v*<br/>gebaut"]
    prodDeploy["deploy nach Prod<br/>nach Anpassung des Tags"]
    prod --> prodImg
    prodImg --> prodDeploy
  end

  feature -->|"Merge Request<br/>Feature-Teams"| develop
  develop -->|"Merge bei Feature Freeze<br/>Integrationsteam"| staging
  staging -->|"Abnahme durch die POs<br/>danach Merge<br/>Integrationsteam"| mainBranch
  mainBranch -->|"Integrationsteam"| prod

  style devCol fill:transparent,stroke:transparent
  style stgCol fill:transparent,stroke:transparent
  style mainCol fill:transparent,stroke:transparent
  style prodCol fill:transparent,stroke:transparent
```

Der Merge nach `develop` veröffentlicht das Image `:develop`. Die Test-VM zieht es. Der Merge nach `staging` veröffentlicht `:staging`. Dort nehmen die POs ab. Der Merge nach `main` veröffentlicht kein Image. Das Prod-Deployment ist danach das Release `v*`, gepinnt über `SEEZEIT_TAG` auf demselben Stack wie Staging.

## VM einrichten

Jede VM bekommt dieselben Pakete, bevor der erste Stack startet. Zuerst Ubuntu und Docker auf den aktuellen Stand bringen. Unattended-upgrades zieht diese Pakete danach weiter:

```bash
sudo apt-get update
sudo apt-get upgrade -y
sudo apt-get install -y unattended-upgrades
sudo dpkg-reconfigure -plow unattended-upgrades
```

Wenn `/var/run/reboot-required` existiert, neu starten, bevor Docker installiert wird.

Docker und Compose v2 installieren und den Benutzer in die Gruppe `docker` aufnehmen:

```bash
sudo apt-get update
sudo apt-get install -y docker.io docker-compose-v2 docker-buildx
sudo usermod -aG docker "$USER"
```

Danach neu anmelden, damit die Gruppe gilt. `docker compose version` muss eine v2-Version ausgeben. Ohne dieses Plugin liest `docker` die Option `-f` selbst und bricht ab.

Docker Compose ist der Start. Host-Dateien und Host-Verzeichnisse hängen mit der Option `:z`, damit Podman sie unter SELinux lesen und schreiben darf. Docker ignoriert `:z`. Der Docker-Socket bleibt ohne diese Option. `podman compose` mit denselben Argumenten ist die Alternative, wenn Podman ausdrücklich verlangt ist oder Docker nicht nutzbar ist, weil es nicht installiert ist oder der Benutzer nicht in der Gruppe `docker` ist.

## Develop-VM

Die VM steht im Hochschulnetz, nicht im öffentlichen Internet. Ports 80 und 8080 bleiben auf das VPN beschränkt.

```mermaid
flowchart LR
  user[Entwickler im VPN]
  subgraph testVm [Test-VM]
    frontend[Frontend]
    backend[Backend]
    watchtower["Watchtower<br/>(updates)"]
  end
  user -->|":80"| frontend
  frontend -->|"/api"| backend
  backend ~~~ watchtower
```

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

Prüfung: `http://<vm>/` und `http://<vm>/api/auth/config`. Die Config-Antwort ist `{"mode":"dev"}`. Anmeldung über das Dropdown als `student`, `student2`, `caretaker`, `caretaker2` oder `clerk`.

Image-Updates stehen unter [Updates](#updates). Eine Änderung an der Compose-Datei braucht auf der VM `git pull` und dasselbe `up -d`. Sofort ziehen:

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

Beide VMs nutzen [`infrastructure/compose.prod.yaml`](../infrastructure/compose.prod.yaml). Der Stack umfasst PostgreSQL, SeaweedFS mit privatem Datenvolume, Keycloak und Watchtower. Der Initialisierungsdienst erzeugt den Zugang zur Anhangsablage vor dem Start von SeaweedFS. Es gibt keinen Dev-Login. Dieselben Sample-Daten wie lokal legt das Profil `prod` an, einschließlich der WGs und Kontrollen. Keycloak-Anmeldenamen sind `student`, `sachbearbeiter`, `objektbetreuer` und `objektbetreuer2`. Die Datenbank veröffentlicht keinen Port. Das Frontend-Image ist Caddy. Es liefert die Oberfläche aus und leitet `/api/` an das Backend. Auf Staging und Produktion sind nur Port 80 und 443 offen. Dort geht nur `/realms/seezeit/` an Keycloak, also der Token-Endpunkt des Logins. `/admin`, andere Realms, `/resources` und `/js` sind von außen nicht erreichbar. Der Browser bleibt auf derselben Herkunft. Port 80 leitet nicht auf 443 um. Die Develop-VM veröffentlicht nur Port 80. Der lokale Build veröffentlicht den Frontend-Port aus `SEEZEIT_HTTP_PORT` und Keycloak weiter auf 8081.

```mermaid
flowchart LR
  user[Nutzer von außen]
  subgraph vm [Staging-VM und Prod-VM]
    frontend[Frontend]
    backend[Backend]
    keycloak[Keycloak]
    postgres[PostgreSQL]
    seaweed[SeaweedFS]
    watchtower["Watchtower<br/>(updates)"]
  end
  user -->|":80 und :443"| frontend
  frontend -->|"/api"| backend
  frontend -->|"/realms/seezeit"| keycloak
  backend -->|Daten| postgres
  backend -->|Anhänge| seaweed
  seaweed ~~~ watchtower
```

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

Der Realm erlaubt die Seiten `http://seezeit-portal.in.htwg-konstanz.de`, `https://seezeit-portal.in.htwg-konstanz.de`, `http://staging-seezeit-portal.in.htwg-konstanz.de` und `https://staging-seezeit-portal.in.htwg-konstanz.de`, dazu die lokalen Herkünfte. Keycloak hat keinen eigenen Datenbankcontainer. Der Datenstand liegt in der eingebauten Datei im Container. Ein neuer Container ist leer und importiert das gemountete Realm erneut. Sitzungen sind dann weg, die Konten kommen aus der Datei zurück. Es gibt keine Selbstregistrierung und keinen Passwort-Reset.

Die Vorlage [`infrastructure/keycloak/seezeit-realm.json.example`](../infrastructure/keycloak/seezeit-realm.json.example) enthält vorerst die bekannten Testpasswörter. Vor dem Start die Kopie anlegen. Ohne sie startet Keycloak nicht:

```bash
cp infrastructure/keycloak/seezeit-realm.json.example infrastructure/keycloak/seezeit-realm.json
```

Die Kopie wird nicht eingecheckt. Dieselbe Kopie braucht der lokale Prod-Stack.

## Updates

Das gilt für die Test-VM, Staging und Produktion. Die Pakete von Ubuntu und Docker sind beim Einrichten der VM schon auf unattended-upgrades gestellt. Watchtower zieht nur einen neuen Digest des Tags, den der Container schon verwendet. Er wechselt den Tag nicht und übernimmt keine Änderung an der Compose-Datei. Dafür auf der VM `git pull` und dasselbe `up -d`. `WATCHTOWER_ROLLING_RESTART` darf nicht gesetzt sein, sonst beendet sich Watchtower, weil das Frontend vom Backend abhängt.

Welcher Digest neu entsteht, hängt von der VM ab:

- Test-VM, Tag `develop`: ein Merge nach `develop` veröffentlicht den Tag. Watchtower zieht den Digest etwa alle fünf Minuten. Der wöchentliche Rebuild baut `develop` nicht neu.
- Staging-VM, Tag `staging`: ein Merge nach `staging` veröffentlicht den Tag. Der wöchentliche Rebuild baut den Branch `staging` neu und schiebt denselben Tag. Watchtower zieht den Digest.
- Produktion, Tag aus `SEEZEIT_TAG`: Watchtower zieht einen neuen Digest genau dieses Tags. Der wöchentliche Rebuild montags um 04:00 UTC baut das neueste veröffentlichte `v*`-Release, das kein Pre-Release ist, erneut und schiebt denselben Tag plus `latest`. Ein RC bleibt auf dem Digest, mit dem er veröffentlicht wurde. Der Sprung auf einen anderen Tag ist eine Änderung von `SEEZEIT_TAG` und ein erneutes `up -d`.

Sofort ziehen. Test-VM:

```bash
docker compose -f infrastructure/compose.develop.yaml run --rm watchtower --run-once
```

Staging und Produktion:

```bash
docker compose -f infrastructure/compose.prod.yaml run --rm watchtower --run-once
```

## Staging und Produktion von außen

Staging und Produktion werden von außen erreichbar. Die Test-VM bleibt im Hochschulnetz. Ein Faktor, kein zweiter. `staging-seezeit-portal.in.htwg-konstanz.de` muss auf die Staging-VM zeigen, `seezeit-portal.in.htwg-konstanz.de` auf die Prod-VM. Solange ein Name woanders hinzeigt, erreicht niemand von außen diese VM, und ein öffentliches Zertifikat auch nicht. Bis dahin bleibt Port 443 auf dem internen Zertifikat von Caddy, und der Port wird nach außen nicht freigegeben.

Auf der Produktion pinnt `infrastructure/.env` den `SEEZEIT_TAG` auf den Pre-Release, dessen Frontend-Image den engen Keycloak-Pfad enthält. Staging nutzt den Tag `staging`. `SEEZEIT_DB_PASSWORD` und `KC_BOOTSTRAP_ADMIN_PASSWORD` bleiben leer, dann gelten die lokalen Defaults. `POSTGRES_PASSWORD` ändert ein schon initialisiertes Datenvolume nicht. `seaweed-data` und `attachment-secret` bleiben stehen, wenn das Datenvolume neu angelegt wird. Der Zugang zur Anhangsablage entsteht im Volume und gehört nicht in die `.env`.

Prüfung von außen, auf beiden VMs: nur die Ports 80 und 443 antworten. `/admin` liefert nicht die Keycloak-Oberfläche. SSH, 8080, 8081 und 5432 sind nicht öffentlich.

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

Vorher die Realm-Vorlage nach `infrastructure/keycloak/seezeit-realm.json` kopieren, sonst startet Keycloak nicht. In den folgenden Befehlen ist `infrastructure/.env` diese lokale Testdatei. Für eine andere Datei den Pfad jeweils ersetzen. Docker Compose mit Buildx und Python 3 müssen installiert sein. Unter PowerShell die Docker-Befehle in eine Zeile schreiben und bei Bedarf `python` statt `python3` verwenden.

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

Ein Push nach `main` veröffentlicht kein Image. Ein GitHub-Release mit Tag `v*` veröffentlicht den Versionstag. Ein Pre-Release, also der RC, veröffentlicht nur diesen Tag und nicht `latest`. Die Produktion setzt `SEEZEIT_TAG` auf genau diesen Tag, zum Beispiel `v1.2.0-rc.1`, und `KEYCLOAK_URL` auf `http://seezeit-portal.in.htwg-konstanz.de`. Watchtower zieht einen neuen Digest desselben Tags, wechselt den Tag aber nicht. Der Sprung von `v1.2.0-rc.1` auf `v1.2.0` ist eine Änderung von `SEEZEIT_TAG` in `infrastructure/.env` und ein erneutes `up -d`. Der wöchentliche Rebuild baut nur das neueste Release, das kein Pre-Release ist. Ein RC bleibt deshalb auf dem Digest, mit dem er veröffentlicht wurde.

### Anderen Token-Aussteller anbinden

Das Backend prüft die Signatur von JWT-Access-Tokens über einen JWKS-Endpunkt sowie Issuer, Audience und Gültigkeitszeit. Keycloak bleibt der Standard für die Browser-Anmeldung im Rahmen von [ADR-0006](architektur/adr/0006-centralize-authentication-and-enforce-scoped-authorization.md).

Für einen anderen Aussteller alle drei Werte in `infrastructure/.env` setzen oder beim direkten Backend-Start als Umgebungsvariablen übergeben.

```dotenv
OIDC_ISSUER_URI=https://login.example.org/tenant
OIDC_AUDIENCE=seezeit-api
OIDC_JWK_SET_URI=https://login.example.org/tenant/jwks
```

Der Issuer muss exakt dem `iss`-Claim entsprechen und die Audience im `aud`-Claim stehen. Der JWKS-Endpunkt muss vom Backend aus erreichbar sein und den öffentlichen RS256-Signaturschlüssel liefern. Nach dem Neustart akzeptiert das Backend den neu konfigurierten Issuer. Fehlt ein `OIDC_*`-Wert, greift der entsprechende bestehende `KEYCLOAK_*`-Wert.

Zum Prüfen einen Access-Token des neuen Ausstellers als `Authorization: Bearer …` an `GET /api/me` senden. Der Nutzer muss mit seinem Paar aus `iss` und `sub` in der Anwendungsdatenbank verknüpft sein. Die Rollen kommen aus der Datenbank. Die drei Variablen konfigurieren die API-Prüfung. Der Browser-Login verwendet weiterhin seine separaten Keycloak-Einstellungen. In `dev` steht der Mock-Login ohne externen Anbieter bereit.
PostgreSQL, `seaweed-data` und `attachment-secret` als zusammengehörigen Datenstand sichern und wiederherstellen. `docker compose down` behält die Volumes. `down -v` löscht sie. Objekt- und Datenbankoperationen bilden keine gemeinsame Transaktion; eine fehlgeschlagene Metadatenspeicherung versucht, das neu geschriebene Objekt zu löschen. Bei Ausfällen oder späterem Transaktions-Rollback können verwaiste Objekte entstehen und müssen bei der Betriebsplanung berücksichtigt werden. Ein Umbenennen oder Leeren des Buckets ersetzt keine Datenmigration.
