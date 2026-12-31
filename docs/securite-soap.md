# Sécurité des services SOAP du legacy (capacité 2)

Les abonnements et lignes restent en SOAP, sans aucune modification du code d'AboApp ni de son WSDL.
Ce qui change, c'est la porte d'entrée : tout appel à `/abo/services/**` passe par la passerelle, qui exige un jeton OAuth 2.0.

## Déroulement d'un appel

1. Le client (la caisse) demande un jeton à Keycloak (flux `client_credentials`).
2. Il envoie son message SOAP à la passerelle avec l'en-tête `Authorization: Bearer <jeton>`.
3. `SecurityConfig` vérifie la signature, l'émetteur et l'expiration du jeton (sinon 401).
4. `SoapAutorisationFilter` lit l'opération demandée dans le corps SOAP et vérifie que le jeton porte le **scope** et un des **rôles** exigés (sinon 403 avec un SOAP Fault).
5. Le message est transmis au legacy **sans aucune modification** ; la réponse revient telle quelle.

Ne passent pas par ce contrôle : les écrans du legacy (ils gardent leur connexion) et l'API REST de portabilité (le service vérifie lui-même ses jetons).

## Droits par opération (AbonnementService, 25 opérations)

| Scope | Rôles autorisés | Opérations |
|---|---|---|
| `abo.read` | conseiller, backoffice, client | listerAbonnements, consulterAbonnement, devisChangementOffre, listerOffres, listerFactures, consulterFacture, simulerFacture, estimerFacture, consommations, getVersion |
| `abo.read` | conseiller, backoffice | rechercherClients, consulterClient, clientParNumero, verifierTarifs |
| `abo.write` | conseiller, backoffice, client | changerOffre |
| `abo.write` | conseiller, backoffice | souscrire, suspendreLigne, reactiverLigne, remplacerSim, creerClient, modifierCoordonnees, enregistrerPaiement, demandePortabilite |
| `abo.admin` | backoffice | resilierAbonnement, lancerFacturationMensuelle |

Le scope **et** un des rôles sont exigés. Toute opération absente de ce tableau est refusée (403).
Le WSDL (`GET ...?wsdl`) demande un jeton valide, quel que soit son scope.

## Droits par opération (PortabiliteService, façade SOAP historique)

Mêmes scopes que l'API REST : `porta.read` (consulterDemande, listerDemandesEnCours), `porta.write` (saisirDemande, annulerDemande), et `porta.decision` avec rôle backoffice ou operateur (changerStatut).

## Contrat SOAP conservé

Les deux WSDL du legacy sont conservés tels quels dans `contracts/` (`AbonnementService.wsdl`, `PortabiliteService.wsdl`).
Le test `SoapContratTest` vérifie que chaque opération de ces WSDL a un droit dans `SoapOperations`, et inversement : une opération
ajoutée au legacy sans droit serait refusée par défaut, et le test le signale. Pour régénérer un WSDL, appeler l'adresse
`...?wsdl` avec un jeton (voir plus bas) et enregistrer la réponse dans `contracts/`.

## Clients Keycloak (realm `tam`)

| Client | Rôle | Scopes `abo.*` |
|---|---|---|
| conseiller-app (caisse des boutiques) | conseiller | abo.read, abo.write |
| selfcare-app (application mobile) | client | abo.read, abo.write |
| backoffice-app | backoffice | abo.read, abo.write, abo.admin |
| operateur-app, legacy-app | operateur, backoffice | aucun |

## Essayer à la main

```bash
cd infra && docker compose --env-file .env up -d --build
TOKEN=$(curl -s -d grant_type=client_credentials -d client_id=conseiller-app \
  -d client_secret="$CONSEILLER_SECRET" \
  http://localhost:8180/realms/tam/protocol/openid-connect/token \
  | python3 -c 'import sys,json; print(json.load(sys.stdin)["access_token"])')

# sans jeton : 401
curl -i http://localhost:8080/abo/services/AbonnementService?wsdl
# avec jeton : le WSDL d'origine
curl -i -H "Authorization: Bearer $TOKEN" http://localhost:8080/abo/services/AbonnementService?wsdl
```

Dans SoapUI : générer la requête depuis le WSDL, pointer son adresse vers `http://localhost:8080/abo/services/AbonnementService`,
et ajouter l'en-tête `Authorization: Bearer <jeton>` dans le panneau Headers.
Avec le jeton de `conseiller-app`, `resilierAbonnement` doit répondre 403 ; avec celui de `backoffice-app`, la requête passe.

Le script `infra/demo-soap.sh` déroule ces vérifications pas à pas (401, contenu du jeton, 200, 403, puis succès du back-office) :
`cd infra && bash demo-soap.sh` (ou `GATEWAY=http://localhost:8090 bash demo-soap.sh` si la passerelle est sur un autre port).

## Contournement par chemin encodé (corrigé)

Un test avec le jeton du conseiller a montré que `/%61bo/services/AbonnementService` (où `%61` est la lettre « a »)
atteignait le legacy sans contrôle de droit : la route et `SecurityConfig` lisent le chemin décodé, alors que le filtre
lisait le chemin brut et ne le reconnaissait pas. Le filtre lit maintenant les segments décodés, comme la route. Le test
`cheminEncodeNeContournePasLeControleDesDroits` empêche le retour de ce défaut. Les chemins avec `//`, `/./`, `/../`,
`;` ou `%2f` sont refusés en 400 avant d'atteindre les règles.

## Limites connues

- Le contrôle porte sur l'opération, pas sur la donnée : un jeton `client` autorisé à `consulterAbonnement` peut demander n'importe quel abonnement. Le lier à son propriétaire demanderait de lire les paramètres de chaque opération.
- Le legacy ne doit pas être joignable en direct : dans `infra/compose.yaml` il ne publie aucun port, seule la passerelle est exposée.
- Les rôles sont lus dans `realm_access.roles` du jeton ; les scopes `abo.*` sont déclarés dans `infra/keycloak/tam-realm.json`.
