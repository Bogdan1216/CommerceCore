"""Exercise the cleanup retry using only the Checkout and Inventory SQL."""
import sqlite3
import unittest
from contextlib import closing
from unittest.mock import patch

from run import Failure, Suite


class CleanupTests(unittest.TestCase):
    def test_retry_cleans_reservations_after_inventory_was_unavailable(self):
        run_id = "a" * 32
        checkout_key = f"e2e-{run_id}-checkout"
        with closing(sqlite3.connect(":memory:")) as database:
            database.executescript("""
                ATTACH DATABASE ':memory:' AS checkout;
                CREATE TABLE checkout.checkout_sessions (id TEXT, idempotency_key TEXT);
                CREATE TABLE checkout.checkout_lines (checkout_id TEXT, reservation_id TEXT);
                CREATE TABLE checkout.notification_outbox (checkout_id TEXT);
                ATTACH DATABASE ':memory:' AS inventory;
                CREATE TABLE inventory.inventory_items (product_id TEXT);
                CREATE TABLE inventory.inventory_reservations (id TEXT);
                CREATE TABLE inventory.cancelled_reservation_ids (reservation_id TEXT);
                INSERT INTO checkout.checkout_lines VALUES ('owned', 'reservation'), ('owned', 'fence');
                INSERT INTO inventory.inventory_reservations VALUES ('reservation'), ('unrelated');
                INSERT INTO inventory.cancelled_reservation_ids VALUES ('fence'), ('unrelated');
            """)
            database.execute("INSERT INTO checkout.checkout_sessions VALUES ('owned', ?)", (checkout_key,))
            database.commit()
            inventory_unavailable = True

            def execute(service, statement):
                if service not in {"checkout", "inventory"}:
                    return "0"
                if statement.startswith("SELECT"):
                    return str(database.execute(statement).fetchone()[0])
                if service == "inventory" and inventory_unavailable:
                    raise Failure("Inventory database unavailable")
                database.executescript(statement)
                return ""

            def rows(service, query):
                if service not in {"checkout", "inventory"}:
                    return []
                database.row_factory = sqlite3.Row
                return [dict(row) for row in database.execute(query)]

            suite = object.__new__(Suite)
            suite.run_id = run_id
            suite.fixtures = {"runId": run_id, "actors": [], "keys": [checkout_key],
                              "categorySlugs": [], "skus": []}
            suite.mailpit = "http://127.0.0.1:28025"
            with (patch.object(suite, "compose"), patch.object(suite, "save_journal"),
                  patch.object(suite, "sql", side_effect=execute), patch.object(suite, "rows", side_effect=rows),
                  patch("run.request", return_value=(200, {"messages": []}, {}, ""))):
                with self.assertRaisesRegex(Failure, "Inventory database unavailable"):
                    suite.cleanup()
                self.assertFalse(suite.fixtures.get("cleanupCompleted", False))

                inventory_unavailable = False
                suite.cleanup()

            self.assertTrue(suite.fixtures["cleanupCompleted"])
            self.assertEqual([], rows("checkout", "SELECT id FROM checkout.checkout_sessions"))
            self.assertEqual([{"id": "unrelated"}], rows("inventory", "SELECT id FROM inventory.inventory_reservations"))
            self.assertEqual([{"reservation_id": "unrelated"}],
                             rows("inventory", "SELECT reservation_id FROM inventory.cancelled_reservation_ids"))
