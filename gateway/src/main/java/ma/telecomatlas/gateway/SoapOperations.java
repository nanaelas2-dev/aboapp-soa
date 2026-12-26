package ma.telecomatlas.gateway;

import java.util.Map;
import java.util.Set;

/**
 * Droit exigé pour chaque opération SOAP du legacy : un scope OAuth 2.0 ET l'un des rôles Keycloak listés.
 * Toute opération absente de ces tables est refusée (refus par défaut).
 */
final class SoapOperations {

    /** Namespace des deux services SOAP (targetNamespace du WSDL, inchangé). */
    static final String NAMESPACE = "http://abo.telecomatlas.ma/";

    record Droit(String scope, Set<String> roles) {}

    private static final Set<String> TOUS = Set.of("conseiller", "backoffice", "client");
    private static final Set<String> PERSONNEL = Set.of("conseiller", "backoffice");
    private static final Set<String> BACKOFFICE = Set.of("backoffice");
    private static final Set<String> DECIDEURS = Set.of("backoffice", "operateur");

    private static Droit lecture(Set<String> roles) { return new Droit("abo.read", roles); }
    private static Droit ecriture(Set<String> roles) { return new Droit("abo.write", roles); }
    private static Droit admin() { return new Droit("abo.admin", BACKOFFICE); }

    /** AbonnementService : 25 opérations. Les 9 de la capacité « abonnements et lignes » sont en tête. */
    static final Map<String, Droit> ABONNEMENT = Map.ofEntries(
            // Capacité 2 : abonnements et lignes
            Map.entry("listerAbonnements", lecture(TOUS)),
            Map.entry("consulterAbonnement", lecture(TOUS)),
            Map.entry("devisChangementOffre", lecture(TOUS)),
            Map.entry("changerOffre", ecriture(TOUS)),
            Map.entry("souscrire", ecriture(PERSONNEL)),
            Map.entry("suspendreLigne", ecriture(PERSONNEL)),
            Map.entry("reactiverLigne", ecriture(PERSONNEL)),
            Map.entry("remplacerSim", ecriture(PERSONNEL)),
            Map.entry("resilierAbonnement", admin()),
            // Reste du legacy, exposé par le même endpoint donc protégé aussi
            Map.entry("listerOffres", lecture(TOUS)),
            Map.entry("creerClient", ecriture(PERSONNEL)),
            Map.entry("modifierCoordonnees", ecriture(PERSONNEL)),
            Map.entry("rechercherClients", lecture(PERSONNEL)),
            Map.entry("consulterClient", lecture(PERSONNEL)),
            Map.entry("clientParNumero", lecture(PERSONNEL)),
            Map.entry("listerFactures", lecture(TOUS)),
            Map.entry("consulterFacture", lecture(TOUS)),
            Map.entry("simulerFacture", lecture(TOUS)),
            Map.entry("estimerFacture", lecture(TOUS)),
            Map.entry("consommations", lecture(TOUS)),
            Map.entry("verifierTarifs", lecture(PERSONNEL)),
            Map.entry("enregistrerPaiement", ecriture(PERSONNEL)),
            Map.entry("demandePortabilite", ecriture(PERSONNEL)),
            Map.entry("lancerFacturationMensuelle", admin()),
            Map.entry("getVersion", lecture(TOUS)));

    /** PortabiliteService (façade SOAP historique) : mêmes scopes que l'API REST de portabilité. */
    static final Map<String, Droit> PORTABILITE = Map.of(
            "consulterDemande", new Droit("porta.read", TOUS),
            "listerDemandesEnCours", new Droit("porta.read", TOUS),
            "saisirDemande", new Droit("porta.write", TOUS),
            "annulerDemande", new Droit("porta.write", TOUS),
            "changerStatut", new Droit("porta.decision", DECIDEURS));

    /** Droit exigé pour une opération d'un service, ou null si le service ou l'opération est inconnu. */
    static Droit droit(String service, String operation) {
        return switch (service) {
            case "AbonnementService" -> ABONNEMENT.get(operation);
            case "PortabiliteService" -> PORTABILITE.get(operation);
            default -> null;
        };
    }

    private SoapOperations() {}
}
