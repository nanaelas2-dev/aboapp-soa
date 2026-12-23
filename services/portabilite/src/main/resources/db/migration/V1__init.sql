CREATE TABLE demande (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  reference VARCHAR(20) UNIQUE,
  code_client VARCHAR(12) NOT NULL,
  msisdn VARCHAR(10) NOT NULL,
  operateur VARCHAR(3) NOT NULL,
  rio VARCHAR(12) NOT NULL,
  statut VARCHAR(10) NOT NULL,
  date_demande DATE NOT NULL,
  date_portage DATE,
  motif_refus VARCHAR(150),
  commentaire VARCHAR(250),
  code_boutique VARCHAR(20),
  msisdn_actif VARCHAR(10) AS (CASE WHEN statut IN ('SAISIE','ENVOYEE','ACCEPTEE') THEN msisdn END) STORED,
  UNIQUE KEY uk_msisdn_actif (msisdn_actif)
);
CREATE TABLE historique_statut (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  demande_id BIGINT NOT NULL,
  statut VARCHAR(10) NOT NULL,
  horodatage TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  FOREIGN KEY (demande_id) REFERENCES demande(id)
);
CREATE TABLE idempotence (
  cle CHAR(36) PRIMARY KEY,
  empreinte CHAR(64) NOT NULL,
  reference VARCHAR(20) NOT NULL
);
