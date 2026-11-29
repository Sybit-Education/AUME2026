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
sudo apt-get install -y docker.io docker-compose-v2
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

[`infrastructure/compose.develop.yaml`](../infrastructure/compose.develop.yaml) startet Frontend, Backend und `nickfedor/watchtower:1.24.2`. Das Backend läuft mit `SPRING_PROFILES_ACTIVE=dev`. Die Sample-Daten kommen aus diesem Profil. Die H2-Datei liegt auf der VM unter `devdata/db`. Der Backend-Container löscht sie bei jedem Start, damit ein neu gezogenes Image seine Sample-Daten neu anlegt. Der lokale Dev-Server mit `./mvnw` lässt die eigene Datei stehen. Keycloak und PostgreSQL laufen hier nicht. Die Anmeldung ist der Dev-Login.

Prüfung: `http://<vm>/` und `http://<vm>/api/auth/config`. Die Config-Antwort ist `{"mode":"dev"}`. Anmeldung über das Dropdown als `student`, `caretaker`, `caretaker2` oder `clerk`.

Watchtower ersetzt nur Container mit dem Label `com.centurylinklabs.watchtower.enable=true`, etwa alle fünf Minuten nach einem neuen `develop`-Digest. Eine Änderung an der Compose-Datei braucht auf der VM `git pull` und dasselbe `up -d`. Sofort ziehen:

```bash
docker compose -f infrastructure/compose.develop.yaml run --rm watchtower --run-once
```

Öffentliche Packages brauchen kein Login. Schlägt der Pull fehl, auf der VM `docker login ghcr.io` mit einem Token `read:packages` ausführen und `~/.docker/config.json` in Watchtower nach `/config.json` mounten. Das Token bleibt außerhalb von Git.

## Stack lokal bauen

Die VM-Dateien ziehen nur Images. [`infrastructure/compose.localbuild.yaml`](../infrastructure/compose.localbuild.yaml) baut Frontend und Backend aus diesem Checkout und lässt Watchtower aus. PostgreSQL und Keycloak bleiben die Images aus `compose.prod.yaml`. Der VM-Befehl ändert sich dadurch nicht. Der Start ist `docker compose`.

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

Beide VMs nutzen [`infrastructure/compose.prod.yaml`](../infrastructure/compose.prod.yaml). Der Stack ist PostgreSQL, ein privates Upload-Volume, Keycloak und Watchtower. Es gibt keine Sample-WGs und keinen Dev-Login. Angelegt werden die vier Testnutzer `student`, `clerk`, `caretaker` und `caretaker2`, dazu die fünf öffentlichen Wohnanlagen Sonnenbühl West I, Sonnenbühl West II, Sonnenbühl Ost Hochhaus, Sonnenbühl Ost Gruppenhäuser und Jungerhalde. Die Testnutzer hängen an Sonnenbühl West I. Keycloak-Anmeldenamen sind `student`, `sachbearbeiter`, `objektbetreuer` und `objektbetreuer2`. Die Datenbank veröffentlicht keinen Port. Das Frontend-Image ist Caddy. Es liefert die Oberfläche aus und leitet `/api/` an das Backend. Auf Staging und Produktion sind nur Port 80 und 443 offen. Dort gehen `/realms/`, `/resources/`, `/admin/` und `/js/` an Keycloak, und der Browser bleibt auf derselben Herkunft. Port 80 leitet nicht auf 443 um. Die Develop-VM veröffentlicht nur Port 80. Der lokale Build veröffentlicht den Frontend-Port aus `SEEZEIT_HTTP_PORT` und Keycloak weiter auf 8081.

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
