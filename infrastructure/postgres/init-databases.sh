#!/bin/sh
set -eu

# psql quotes password values as SQL literals; do not interpolate shell values into SQL.
psql --username "$POSTGRES_USER" --dbname postgres --set ON_ERROR_STOP=1 <<'SQL'
\getenv identity_password IDENTITY_DB_PASSWORD
\getenv catalog_password CATALOG_DB_PASSWORD
\getenv inventory_password INVENTORY_DB_PASSWORD
\getenv cart_password CART_DB_PASSWORD
\getenv checkout_password CHECKOUT_DB_PASSWORD
\getenv order_password ORDER_DB_PASSWORD
\getenv payment_password PAYMENT_DB_PASSWORD

CREATE ROLE identity_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'identity_password';
CREATE DATABASE commercecore_identity OWNER identity_user;
REVOKE ALL ON DATABASE commercecore_identity FROM PUBLIC;

CREATE ROLE catalog_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'catalog_password';
CREATE DATABASE commercecore_catalog OWNER catalog_user;
REVOKE ALL ON DATABASE commercecore_catalog FROM PUBLIC;

CREATE ROLE inventory_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'inventory_password';
CREATE DATABASE commercecore_inventory OWNER inventory_user;
REVOKE ALL ON DATABASE commercecore_inventory FROM PUBLIC;

CREATE ROLE cart_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'cart_password';
CREATE DATABASE commercecore_cart OWNER cart_user;
REVOKE ALL ON DATABASE commercecore_cart FROM PUBLIC;

CREATE ROLE checkout_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'checkout_password';
CREATE DATABASE commercecore_checkout OWNER checkout_user;
REVOKE ALL ON DATABASE commercecore_checkout FROM PUBLIC;

CREATE ROLE order_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'order_password';
CREATE DATABASE commercecore_order OWNER order_user;
REVOKE ALL ON DATABASE commercecore_order FROM PUBLIC;

CREATE ROLE payment_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'payment_password';
CREATE DATABASE commercecore_payment OWNER payment_user;
REVOKE ALL ON DATABASE commercecore_payment FROM PUBLIC;
\i /run/commercecore/create-notification-database.sql
SQL
