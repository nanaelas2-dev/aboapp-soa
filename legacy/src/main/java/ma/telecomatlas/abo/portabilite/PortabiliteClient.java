package ma.telecomatlas.abo.portabilite;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Seul acces du legacy aux demandes de portabilite : l'API REST du nouveau service. */
public final class PortabiliteClient {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String EN_COURS = "statut=SAISIE&statut=ENVOYEE&statut=ACCEPTEE";

    private static final String API = System.getProperty("porta.api.url", "http://portabilite:8080/api/v1");
    private static final String TOKEN_URL = System.getProperty("porta.token.url",
            "http://keycloak:8080/realms/tam/protocol/openid-connect/token");

    private static String jeton;
    private static long expiration;

    private PortabiliteClient() {
    }

    /** Erreur de l'API (status HTTP) ou service injoignable (status 0). */
    public static class Erreur extends RuntimeException {
        private static final long serialVersionUID = 1L;
        public final int status;

        Erreur(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public static String creer(Map<String, Object> demande) {
        return appel("POST", "/portabilites", demande).path("reference").asText();
    }

    /** null si la demande n'existe pas. */
    public static JsonNode trouver(String reference) {
        try {
            return appel("GET", "/portabilites/" + encoder(reference), null);
        } catch (Erreur e) {
            if (e.status == 404) {
                return null;
            }
            throw e;
        }
    }

    public static List<JsonNode> listerEnCours() {
        return lister(EN_COURS);
    }

    public static boolean enCours(String msisdn) {
        return !lister(EN_COURS + "&msisdn=" + encoder(msisdn)).isEmpty();
    }

    /** Lignes au format attendu par client.jsp, la plus recente d'abord. */
    public static List<Map<String, Object>> lignesFiche(String codeClient) {
        String[][] champs = { { "REF_DEMANDE", "reference" }, { "MSISDN", "msisdn" }, { "OPERATEUR_DONNEUR", "operateurDonneur" },
                { "DATE_DEMANDE", "dateDemande" }, { "DATE_PORTAGE", "datePortage" }, { "STATUT", "statut" },
                { "COMMENTAIRE", "commentaire" }, { "MOTIF_REFUS", "motifRefus" } };
        List<Map<String, Object>> lignes = new ArrayList<Map<String, Object>>();
        for (JsonNode d : lister("codeClient=" + encoder(codeClient))) {
            Map<String, Object> ligne = new HashMap<String, Object>();
            for (String[] c : champs) {
                ligne.put(c[0], texte(d, c[1]));
            }
            lignes.add(ligne);
        }
        Collections.reverse(lignes);
        return lignes;
    }

    public static void annuler(String reference) {
        appel("POST", "/portabilites/" + encoder(reference) + "/annulation", null);
    }

    public static void decider(String reference, String resultat, String motif) {
        Map<String, Object> corps = new HashMap<String, Object>();
        corps.put("resultat", resultat);
        corps.put("motif", motif);
        appel("POST", "/portabilites/" + encoder(reference) + "/decision", corps);
    }

    public static void porter(String reference) {
        appel("POST", "/portabilites/" + encoder(reference) + "/portage", null);
    }

    public static String texte(JsonNode noeud, String champ) {
        JsonNode v = noeud.get(champ);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static List<JsonNode> lister(String filtre) {
        List<JsonNode> res = new ArrayList<JsonNode>();
        for (int page = 0;; page++) {
            JsonNode r = appel("GET", "/portabilites?size=100&page=" + page + "&" + filtre, null);
            for (JsonNode d : r.path("contenu")) {
                res.add(d);
            }
            if (r.path("contenu").size() == 0 || res.size() >= r.path("total").asInt()) {
                return res;
            }
        }
    }

    private static JsonNode appel(String methode, String chemin, Object corps) {
        try {
            HttpURLConnection c = ouvrir(API + chemin, methode);
            c.setRequestProperty("Authorization", "Bearer " + jeton());
            if ("POST".equals(methode)) {
                c.setRequestProperty("Idempotency-Key", UUID.randomUUID().toString());
                envoyer(c, "application/json", corps == null ? new byte[0] : JSON.writeValueAsBytes(corps));
            }
            return lire(c);
        } catch (IOException e) {
            throw new Erreur(0, "service portabilite indisponible");
        }
    }

    private static synchronized String jeton() throws IOException {
        if (jeton == null || System.currentTimeMillis() > expiration) {
            HttpURLConnection c = ouvrir(TOKEN_URL, "POST");
            String form = "grant_type=client_credentials&client_id=legacy-app&client_secret="
                    + encoder(System.getProperty("porta.client.secret", ""));
            envoyer(c, "application/x-www-form-urlencoded", form.getBytes("UTF-8"));
            JsonNode r = lire(c);
            jeton = r.path("access_token").asText();
            expiration = System.currentTimeMillis() + (r.path("expires_in").asLong() - 60) * 1000;
        }
        return jeton;
    }

    private static HttpURLConnection ouvrir(String url, String methode) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(methode);
        c.setConnectTimeout(3000);
        c.setReadTimeout(15000);
        return c;
    }

    private static void envoyer(HttpURLConnection c, String type, byte[] corps) throws IOException {
        c.setRequestProperty("Content-Type", type);
        c.setDoOutput(true);
        try (OutputStream o = c.getOutputStream()) {
            o.write(corps);
        }
    }

    private static JsonNode lire(HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        InputStream flux = status < 400 ? c.getInputStream() : c.getErrorStream();
        JsonNode r = null;
        if (flux != null) {
            try (InputStream in = flux) {
                r = JSON.readTree(in);
            }
        }
        if (status >= 400) {
            String detail = r == null ? null : texte(r, "detail");
            throw new Erreur(status, detail == null ? "erreur portabilite HTTP " + status : detail);
        }
        return r;
    }

    private static String encoder(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
