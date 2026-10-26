\getenv notification_password NOTIFICATION_DB_PASSWORD

SELECT format('CREATE ROLE notification_user LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD %L', :'notification_password')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'notification_user')
\gexec
SELECT 'CREATE DATABASE commercecore_notification OWNER notification_user'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'commercecore_notification')
\gexec
REVOKE ALL ON DATABASE commercecore_notification FROM PUBLIC;
