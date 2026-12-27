#!/usr/bin/env bash
# Démonstration pas à pas de la sécurité des services SOAP (capacité 2).
# Usage, depuis infra/ :  GATEWAY=http://localhost:8090 bash demo-soap.sh
# Par défaut : passerelle sur http://localhost:8080, Keycloak sur http://localhost:8180.
set -u
cd "$(dirname "$0")" || exit 1
GATEWAY="${GATEWAY:-http://localhost:8080}"
KEYCLOAK="${KEYCLOAK:-http://localhost:8180}"
SERVICE="$GATEWAY/abo/services/AbonnementService"
NS='xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:abo="http://abo.telecomatlas.ma/"'
RESILIER='<abo:resilierAbonnement><numContrat>INEXISTANT-TEST</numContrat><dateResiliation>2026-12-26</dateResiliation></abo:resilierAbonnement>'
OFFRES='<abo:listerOffres><codeBoutique>CASA01</codeBoutique></abo:listerOffres>'

secret() { grep "^$1=" .env | cut -d= -f2-; }

# Jeton OAuth 2.0 (flux client_credentials) : $1 = client Keycloak, $2 = nom du secret dans .env
jeton() {
  curl -s -d grant_type=client_credentials -d client_id="$1" -d client_secret="$(secret "$2")" \
    "$KEYCLOAK/realms/tam/protocol/openid-connect/token" |
    python3 -c 'import sys,json; print(json.load(sys.stdin)["access_token"])'
}

# Affiche le contenu utile d'un jeton (client, scopes, rôles), jamais le jeton lui-même
contenu() {
  python3 - "$1" <<'PY'
import sys, json, base64
p = sys.argv[1].split('.')[1]
p += '=' * (-len(p) % 4)
d = json.loads(base64.urlsafe_b64decode(p))
print("client :", d.get("azp"))
print("scopes :", d.get("scope"))
print("roles  :", d.get("realm_access", {}).get("roles"))
PY
}

# Envoie un message SOAP : $1 = jeton, $2 = contenu du corps ; affiche la réponse puis le code HTTP
soap() {
  curl -s -w "\nHTTP %{http_code}\n" -H "Authorization: Bearer $1" -H "Content-Type: text/xml;charset=UTF-8" \
    -d "<soapenv:Envelope $NS><soapenv:Body>$2</soapenv:Body></soapenv:Envelope>" "$SERVICE"
}

etape() { clear; echo "=== $1 ==="; echo; }
pause() { echo; read -r -p "Capture d'écran, puis Entrée pour la suite... " _; }

T_CONS=$(jeton conseiller-app CONSEILLER_SECRET)
T_BO=$(jeton backoffice-app BACKOFFICE_SECRET)
if [ -z "$T_CONS" ] || [ -z "$T_BO" ]; then
  echo "Impossible d'obtenir les jetons : Keycloak est-il démarré sur $KEYCLOAK ?"; exit 1
fi

etape "1. Sans jeton : la passerelle refuse (401)"
curl -si "$SERVICE?wsdl" | head -n 3
pause

etape "2. Le jeton du conseiller contient ses scopes et ses rôles"
contenu "$T_CONS"
pause

etape "3. Avec ce jeton, le WSDL du legacy est servi, inchangé (200)"
curl -s -H "Authorization: Bearer $T_CONS" "$SERVICE?wsdl" | head -c 300; echo " [...]"
curl -s -o /dev/null -w "HTTP %{http_code}\n" -H "Authorization: Bearer $T_CONS" "$SERVICE?wsdl"
pause

etape "4. Le conseiller peut lire : listerOffres (scope abo.read)"
soap "$T_CONS" "$OFFRES" | tail -n 1
pause

etape "5. Le conseiller ne peut pas résilier : resilierAbonnement exige abo.admin + backoffice (403)"
soap "$T_CONS" "$RESILIER"
pause

etape "6. Le jeton du back-office contient abo.admin"
contenu "$T_BO"
pause

etape "7. Le back-office peut résilier : le message atteint le legacy (réponse du legacy, numéro volontairement inexistant)"
soap "$T_BO" "$RESILIER"
echo
