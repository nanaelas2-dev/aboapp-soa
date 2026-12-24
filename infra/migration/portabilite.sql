-- A lancer une fois, apres le demarrage du service (tables creees par Flyway). Relancable sans doublon.
SET NAMES utf8mb4;
START TRANSACTION;
INSERT INTO tam_porta.demande (reference, code_client, msisdn, operateur, rio, statut, date_demande, date_portage,
                               motif_refus, commentaire, code_boutique, saisi_par)
SELECT p.REF_DEMANDE, c.CODE_CLIENT, p.MSISDN, UPPER(p.OPERATEUR_DONNEUR), p.CODE_RIO, p.STATUT, p.DATE_DEMANDE, p.DATE_PORTAGE,
       p.MOTIF_REFUS, p.COMMENTAIRE, b.CODE_BOUTIQUE, p.SAISI_PAR
FROM tam_abo.DEMANDE_PORTABILITE p
JOIN tam_abo.CLIENT c ON c.ID_CLIENT = p.ID_CLIENT
LEFT JOIN tam_abo.BOUTIQUE b ON b.ID_BOUTIQUE = p.ID_BOUTIQUE
WHERE NOT EXISTS (SELECT 1 FROM tam_porta.demande d WHERE d.reference = p.REF_DEMANDE)
ORDER BY p.ID_DEMANDE;
-- un seul point d'historique : le legacy ne conservait pas les dates de changement
INSERT INTO tam_porta.historique_statut (demande_id, statut, horodatage)
SELECT d.id, d.statut, d.date_demande FROM tam_porta.demande d
WHERE NOT EXISTS (SELECT 1 FROM tam_porta.historique_statut h WHERE h.demande_id = d.id);
COMMIT;
SELECT (SELECT COUNT(*) FROM tam_abo.DEMANDE_PORTABILITE) AS legacy,
       (SELECT COUNT(*) FROM tam_porta.demande d JOIN tam_abo.DEMANDE_PORTABILITE p ON p.REF_DEMANDE = d.reference) AS migrees;
