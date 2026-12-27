# AboApp : portabilité du numéro en REST

La portabilité entrante d'AboApp (Télécom Atlas Mobile) est extraite dans un service Spring Boot 3, derrière une passerelle (Strangler Fig). Le reste de l'application reste dans le legacy.

## Architecture

| Composant | Rôle | Accès depuis le poste |
|---|---|---|
| `gateway` | Passerelle : `/api/v1/portabilites` et `/abo/**` | http://localhost:8080 |
| `portabilite` | Service REST, base `tam_porta` | via la passerelle |
| `legacy` | AboApp (SOAP, écrans web), base `tam_abo` | via la passerelle |
| `keycloak` | OAuth 2.0, realm `tam` | http://localhost:8180 |
| `rabbitmq` | File d'envoi vers l'opérateur | http://localhost:15672 (utilisateur `tam`) |
| `operateur` | Opérateur donneur simulé (WireMock) | interne |
| `mysql` | Les deux bases | interne |

Contrat : `contracts/portabilite-openapi.yaml`.

Cycle de vie : `SAISIE` → `ENVOYEE` (automatique) → `ACCEPTEE` → `PORTEE`. Une demande `ENVOYEE` peut être `REFUSEE`. Une demande non terminée peut être `ANNULEE`.

## 1. Prérequis

- Git et Docker Desktop (démarré).
- Ports libres : 8080, 8180, 15672 (et 9090, 16686 pour l'observabilité).
- Pour les tests de contrat hors Docker : JDK 17 et Maven.
- SoapUI pour les essais SOAP.

Les commandes sont données pour l'invite de commandes Windows (`cmd`).

## 2. Installer

```bat
git clone https://github.com/nanaelas2-dev/aboapp-soa.git
cd aboapp-soa
git checkout chore/init-monorepo
copy infra\.env.dev.example infra\.env.dev
```

Remplir `infra\.env.dev` (lettres et chiffres). Ce fichier ne doit jamais être commité.

`ABO_DB_PASSWORD` doit être le mot de passe de l'utilisateur `abo_app` défini dans `infra\init\tam_abo.sql`.

## 3. Lancer

```bat
cd infra
set COMPOSE_FILE=compose.yaml;compose.dev.yaml
set COMPOSE_ENV_FILES=.env.dev
docker compose up -d --build
docker compose ps
docker compose logs -f portabilite
```

Les deux lignes `set` sont à refaire dans chaque nouveau terminal.

Attendre `Started PortabiliteApplication`. Au premier démarrage (volume vide), MySQL exécute les scripts de `infra\init`.

### Reprendre les anciennes demandes (une fois)

```bat
docker compose cp migration/portabilite.sql mysql:/tmp/porta.sql
docker compose exec mysql sh -c "mysql -uroot -p$MYSQL_ROOT_PASSWORD -e 'source /tmp/porta.sql'"
```

Les colonnes `legacy` et `migrees` doivent être égales.

### Recette et production

| Environnement | Passerelle | Keycloak | Particularité |
|---|---|---|---|
| dev | 8080 | 8180 | console RabbitMQ publiée |
| recette | 8090 | 8280 | redémarrage automatique |
| prod | 8100 | 8380 | Keycloak en mode `start` avec base MySQL, sans TLS |

Chaque environnement a son nom de projet, donc ses propres volumes. Copier `.env.prod.example` en `.env.prod`, le remplir avec des secrets différents, puis depuis `infra`, dans un nouveau terminal :

```bat
docker compose -f compose.yaml -f compose.prod.yaml --env-file .env.prod up -d --build
```

Pour la recette, remplacer `prod` par `recette`. Les commandes de test ci-dessous utilisent les ports du dev.

## 4. Tester

### Obtenir un jeton

```bat
curl -s -X POST http://localhost:8180/realms/tam/protocol/openid-connect/token -d "grant_type=client_credentials&client_id=backoffice-app&client_secret=VOTRE_BACKOFFICE_SECRET"
set TOKEN=valeur_de_access_token
```

| Client | Secret dans `.env.dev` | Droits |
|---|---|---|
| `conseiller-app` | `CONSEILLER_SECRET` | lire, saisir, annuler |
| `backoffice-app` | `BACKOFFICE_SECRET` | tout, dont décision et portage |
| `selfcare-app` | `SELFCARE_SECRET` | ses demandes seulement (`C0010037`) |
| `operateur-app` | `OPERATEUR_SECRET` | décision et portage |

Un jeton dure 30 minutes.

### Parcours nominal (jeton back-office)

Choisir un numéro jamais utilisé et une nouvelle `Idempotency-Key` à chaque essai.

```bat
curl -i -X POST http://localhost:8080/api/v1/portabilites -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -H "Idempotency-Key: 99999999-0000-0000-0000-000000000001" -d "{\"codeClient\":\"C0010037\",\"msisdn\":\"0699000901\",\"operateurDonneur\":\"IAM\",\"rio\":\"25E290693\"}"
```

Noter la référence, attendre quelques secondes, puis :

```bat
set REF=PRT9xxxxxxxx
curl -s http://localhost:8080/api/v1/portabilites/%REF% -H "Authorization: Bearer %TOKEN%"
curl -i -X POST http://localhost:8080/api/v1/portabilites/%REF%/decision -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"resultat\":\"ACCEPTEE\"}"
curl -i -X POST http://localhost:8080/api/v1/portabilites/%REF%/portage -H "Authorization: Bearer %TOKEN%"
```

Statuts attendus : `ENVOYEE`, `ACCEPTEE`, puis `PORTEE`.

### Erreurs et sécurité

| Essai | Attendu |
|---|---|
| Appel sans jeton | 401 |
| `portage` avec le jeton conseiller | 403 |
| `portage` sur une demande déjà portée | 409 |
| Deuxième demande en cours sur le même numéro (nouvelle clé) | 409 |
| Même clé et même corps | 201, même référence |
| `codeClient` inexistant | 422 |
| Refus sans motif sur une demande `ENVOYEE` | 422 |
| Self-care : demande d'un autre client | 404 |

### Panne de RabbitMQ

```bat
docker compose stop rabbitmq
```

Créer une demande : 201, elle reste `SAISIE`.

```bat
docker compose start rabbitmq
```

Elle passe ensuite seule à `ENVOYEE`.

### Legacy (SoapUI et écrans)

- WSDL : http://localhost:8080/abo/services/
- Dans SoapUI, forcer l'adresse `http://localhost:8080/abo/services/PortabiliteService` (ou `AbonnementService`).

| Essai | Attendu |
|---|---|
| `saisirDemande` avec un nouveau numéro | référence `PRT9...`, visible en REST |
| `consulterDemande` sur une ancienne référence | demande migrée |
| Fiche client dans l'écran web | tableau Portabilité rempli |
| Résiliation avec une demande en cours sur le numéro | refus |
| Service `portabilite` arrêté, fiche client | « service indisponible », la page s'affiche |

Arrêt et reprise du service : `docker compose stop portabilite`, puis `docker compose start portabilite`.

### Tests de contrat

Depuis la racine :

```bat
mvn -B -f services/portabilite/pom.xml verify
```

## 5. Observabilité

Télécharger l'agent OpenTelemetry (une fois, depuis la racine) :

```bat
curl -L -o infra\otel\agent.jar https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.28.1/opentelemetry-javaagent.jar
cd infra
docker compose -f compose.yaml -f compose.dev.yaml -f compose.observabilite.yaml up -d --build
```

| Élément | Où |
|---|---|
| Logs JSON (service et passerelle) | `docker compose logs portabilite` |
| Métriques | http://localhost:9090/targets |
| Health check | http://localhost:8080/actuator/health |
| Traces | http://localhost:16686 |

L'envoi à l'opérateur apparaît dans une trace distincte de la saisie (outbox).

## 6. Intégration continue

`.github/workflows/ci.yml` : build et tests, tests de contrat, SonarCloud, scan Trivy, construction des images.

SonarCloud demande le secret `SONAR_TOKEN` et les variables `SONAR_ORG` et `SONAR_PROJECT`, avec l'analyse automatique désactivée.

## 7. Arrêter et dépanner

```bat
docker compose down
```

`down -v` supprime aussi les bases : les données sont perdues.

| Problème | Piste |
|---|---|
| `02-porta.sh` échoue (`\r`) | le fichier doit avoir des fins de ligne LF |
| Base `tam_porta` absente sur un ancien volume | `docker compose exec mysql sh /docker-entrypoint-initdb.d/02-porta.sh` |
| 401 avec un jeton | jeton expiré, ou demandé sur une autre adresse que `localhost:8180` |
| Le realm ne reflète pas une modification | `docker compose up -d --force-recreate keycloak` |
| Port 8080 occupé | arrêter le Tomcat lancé hors Docker |

## Limites connues

- Les services SOAP sous `/abo/**` ne sont pas authentifiés, alors que le legacy agit avec les droits back-office.
- La date de portage n'est pas contrôlée au moment du portage.
- Seule la portabilité entrante est gérée.
- L'opérateur est simulé ; les profils sont des comptes machine.
- Les nouvelles demandes n'enregistrent pas `saisiPar`.
- En dev et recette, Keycloak tourne en mode développement ; la production n’a pas de TLS et utilise les mêmes profils de démonstration.
