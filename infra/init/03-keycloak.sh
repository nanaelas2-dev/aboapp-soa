# Base de Keycloak : seulement si KC_DB_PASSWORD est défini (prod)
if [ -n "$KC_DB_PASSWORD" ]; then
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE DATABASE IF NOT EXISTS keycloak CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'keycloak'@'%' IDENTIFIED BY '$KC_DB_PASSWORD';
GRANT ALL PRIVILEGES ON keycloak.* TO 'keycloak'@'%';
SQL
fi
