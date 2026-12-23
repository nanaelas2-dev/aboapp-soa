ALTER TABLE demande
  ADD COLUMN nb_envois INT NOT NULL DEFAULT 0,
  ADD COLUMN dernier_envoi TIMESTAMP(3) NULL;
CREATE TABLE outbox (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  reference VARCHAR(20) NOT NULL,
  publie_le TIMESTAMP(3) NULL,
  KEY idx_outbox (reference, publie_le)
);
