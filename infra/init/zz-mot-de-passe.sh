# Passe après tam_abo.sql : remplace le mot de passe écrit dans le script par celui de l'environnement
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
ALTER USER 'abo_app'@'%' IDENTIFIED BY '$ABO_DB_PASSWORD';
ALTER USER 'abo_app'@'localhost' IDENTIFIED BY '$ABO_DB_PASSWORD';
SQL
