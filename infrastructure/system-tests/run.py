#!/usr/bin/env python3
"""Explicit local system gate. Python 3.11+, standard library only; never run by Maven."""

import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from decimal import Decimal
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid


ROOT = Path(__file__).resolve().parents[2]
ASSETS = Path(__file__).resolve().parent
OUTPUT = ROOT / ".local" / "system-tests"
APPS = ["identity-service", "catalog-service", "inventory-service", "cart-service",
        "checkout-service", "order-service", "payment-service", "notification-service", "api-gateway"]
PORTS = {"GATEWAY_HOST_PORT": "28087", "PAYMENT_HOST_PORT": "28086",
         "PROMETHEUS_HOST_PORT": "29090", "GRAFANA_HOST_PORT": "23000", "MAILPIT_HOST_PORT": "28025"}


class Failure(RuntimeError):
    """Only controlled, non-sensitive diagnostics may enter the public report."""


def require(condition, message):
    if not condition:
        raise Failure(message)


def literal(value):
    return "'" + str(value).replace("'", "''") + "'"


def csv(values):
    return ",".join(literal(value) for value in values) or "NULL"


def request(url, method="GET", body=None, headers=None, timeout=45):
    payload = None if body is None else json.dumps(body, separators=(",", ":")).encode()
    headers = dict(headers or {})
    if payload is not None:
        headers.setdefault("Content-Type", "application/json")
    req = urllib.request.Request(url, data=payload, headers=headers, method=method)
    try:
        response = urllib.request.urlopen(req, timeout=timeout)
    except urllib.error.HTTPError as failure:
        response = failure
    with response:
        raw = response.read()
        try:
            result = json.loads(raw, parse_float=Decimal) if raw else None
        except (ValueError, UnicodeError):
            result = None
        return response.status, result, raw, dict(response.headers)


class Suite:
    def __init__(self, args):
        self.args = args
        self.run_id = args.cleanup or uuid.uuid4().hex
        require(bool(re.fullmatch("[a-f0-9]{32}", self.run_id)), "Invalid cleanup run ID")
        self.directory = OUTPUT / self.run_id
        self.directory.mkdir(parents=True, exist_ok=True)
        self.journal = self.directory / "fixtures.json"
        self.journal_lock = threading.Lock()
        self.fixtures = (json.loads(self.journal.read_text(encoding="utf-8")) if args.cleanup
                         else {"runId": self.run_id, "actors": [], "keys": [], "categorySlugs": [], "skus": []})
        self.results = []
        self.outcome = "RUNNING"
        self.started = time.monotonic()
        self.original_env = os.environ.copy()
        self.env = self.original_env.copy()
        self.env.update(PORTS)
        self.env["IDENTITY_JWT_ISSUER"] = "http://localhost:28087"
        self.env["STRIPE_SECRET_KEY"] = "sk_test_system_" + secrets.token_hex(24)
        self.env["STRIPE_WEBHOOK_SECRET"] = "whsec_system_" + secrets.token_hex(24)
        self.external = args.stripe or self.fixtures.get("external", False)
        self.fixtures["external"] = self.external
        self.project = "commercecore-system-stripe" if self.external else "commercecore-system-resilience"
        self.docker = shutil.which("docker")
        if not self.docker and os.name == "nt":
            candidate = Path(os.environ.get("ProgramFiles", "C:/Program Files")) / "Docker/Docker/resources/bin/docker.exe"
            if candidate.exists():
                self.docker = str(candidate)
        require(bool(self.docker), "Docker CLI is required")
        self.base = [self.docker, "compose", "--project-name", self.project, "-f", str(ROOT / "compose.yaml")]
        if not self.external:
            self.base += ["-f", str(ASSETS / "compose.yaml")]
        self.gateway = "http://127.0.0.1:28087"
        self.mailpit = "http://127.0.0.1:28025"
        self.default_services = []
        self.paused_default = False
        self.stack_started = False
        self.actors = []
        self.private_values = []
        self.flows = []
        self.api_version = None
        self.last_observation = "no state observed yet"
        self.listener = None
        self.listener_thread = None
        self.listener_ready = threading.Event()
        self.external_key = None
        self.credentials = self.local_settings()
        self.save_journal()

    @staticmethod
    def local_settings():
        settings = {}
        path = ROOT / ".env"
        require(path.is_file(), "Prepare ignored .env and Identity keys using docs/local-runtime.md")
        for line in path.read_text(encoding="utf-8-sig").splitlines():
            match = re.fullmatch(r"([A-Z_]+)=(.*)", line)
            if match:
                settings[match[1]] = match[2].strip().strip("'\"")
        settings.update({key: value for key, value in os.environ.items() if key in settings})
        return settings

    def save_journal(self):
        # Only fixture names/UUIDs, never credentials, emails, tokens or provider payloads.
        with self.journal_lock:
            temporary = self.journal.with_suffix(".next")
            temporary.write_text(json.dumps(self.fixtures, indent=2) + "\n", encoding="utf-8")
            temporary.replace(self.journal)

    def execute(self, command, *, stdin=None, timeout=120, check=True, environment=None):
        try:
            result = subprocess.run(command, cwd=ROOT, env=self.env if environment is None else environment, input=stdin,
                                    capture_output=True, text=True, encoding="utf-8", timeout=timeout)
        except (OSError, subprocess.TimeoutExpired) as failure:
            raise Failure("A bounded Docker/operator command could not complete; output withheld") from failure
        if check and result.returncode:
            safe_output = result.stderr + "\n" + result.stdout
            for value in {**self.credentials, **self.env}.values():
                if len(value) >= 12:
                    safe_output = safe_output.replace(value, "[redacted]")
            safe_output = re.sub(r"(?:sk_(?:test|live)_|whsec_|eyJ)[A-Za-z0-9_.-]+", "[redacted]", safe_output)
            # Docker infrastructure errors are useful; never emit expanded configuration or SQL.
            lines = [line for line in safe_output.splitlines()
                     if re.search(r"Error response from daemon|error while|failed to|unable to|port is already|not found|unhealthy|dependency failed|exited|curl:", line, re.I)]
            detail = "; ".join(lines[-3:])[:700] or "captured output withheld to protect credentials"
            raise Failure("Docker/operator command failed (exit " + str(result.returncode) + "): " + detail)
        return result

    def compose(self, *args, timeout=180, stdin=None, check=True):
        return self.execute(self.base + list(args), timeout=timeout, stdin=stdin, check=check)

    @contextmanager
    def scenario(self, name):
        started = time.monotonic()
        entry = {"scenario": name, "result": "FAILED"}
        self.results.append(entry)
        print("RUN ", name, flush=True)
        try:
            yield
        except Failure as failure:
            entry["detail"] = str(failure)
            raise
        else:
            entry["result"] = "PASSED"
            print("PASS", name, flush=True)
        finally:
            entry["seconds"] = round(time.monotonic() - started, 2)
            self.report()

    def report(self):
        result = {"runId": self.run_id, "result": self.outcome, "mode": "stripe-sandbox" if self.external else "deterministic",
                  "seconds": round(time.monotonic() - self.started, 2), "scenarios": self.results}
        (self.directory / "result.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")

    def wait(self, label, predicate, seconds=120, interval=1):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            try:
                if predicate():
                    return
            except (urllib.error.URLError, TimeoutError, ConnectionError):
                pass
            time.sleep(interval)
        raise Failure("Deadline exceeded: " + label + "; last observed: " + self.last_observation)

    def api(self, path, method="GET", body=None, actor=None, expected=200, headers=None):
        headers = dict(headers or {})
        if actor:
            headers["Authorization"] = "Bearer " + actor["accessToken"]
        result = request(self.gateway + path, method, body, headers)
        if isinstance(result[1], dict):
            self.private_values.extend(result[1][key] for key in ["accessToken", "refreshToken", "clientSecret"]
                                       if result[1].get(key))
        state = result[1].get("status") if isinstance(result[1], dict) else None
        self.last_observation = f"{method} {path.split('?')[0]} HTTP {result[0]}"
        if isinstance(state, str) and re.fullmatch("[A-Z_]{1,40}", state):
            self.last_observation += "; business state " + state
        problem = result[1].get("detail", "") if isinstance(result[1], dict) else ""
        safe_detail = "; " + problem if re.fullmatch(r"[A-Za-z .-]{1,160}", problem) else "; body withheld"
        require(result[0] == expected, f"{method} {path.split('?')[0]} expected HTTP {expected}, observed {result[0]}" + safe_detail)
        return result[1]

    def sql(self, service, statement):
        role = service + "_user"
        command = f'PGPASSWORD="${service.upper()}_DB_PASSWORD" psql -h 127.0.0.1 -U {role} -d commercecore_{service} -v ON_ERROR_STOP=1 -t -A'
        result = self.compose("exec", "-T", "postgres", "sh", "-c", command, stdin=statement, timeout=45)
        return result.stdout.strip()

    def rows(self, service, query):
        text = self.sql(service, "SELECT COALESCE(json_agg(row_to_json(found)), '[]')::text FROM (" + query + ") found;")
        rows = json.loads(text, parse_float=Decimal)
        self.last_observation = service + ": " + str(len(rows)) + " observed rows"
        if rows and isinstance(rows[0].get("status"), str):
            status = rows[0]["status"]
            if re.fullmatch("[A-Z_]{1,40}", status):
                self.last_observation += "; state=" + status + "; attempt=" + str(rows[0].get("attempt_count", 0))
        return rows

    def network(self, service, target, path, method="GET", body=None, token=None, port=8080, timeout=20):
        config = ["silent", "show-error", f"max-time={timeout}", f'url="http://{target}:{port}{path}"',
                  f'request="{method}"', 'write-out="\\n%{http_code}"']
        if token:
            config.append('header="Authorization: Bearer ' + token + '"')
        if body is not None:
            encoded = json.dumps(body, separators=(",", ":")).replace("\\", "\\\\").replace('"', '\\"')
            config += ['header="Content-Type: application/json"', 'data="' + encoded + '"']
        output = self.compose("exec", "-T", service, "curl", "--config", "-", stdin="\n".join(config)).stdout
        payload, status = output.rsplit("\n", 1)
        return int(status), json.loads(payload) if payload else None

    def health(self, service):
        return self.network("api-gateway", service, "/actuator/health", timeout=45)[0]

    def queue(self, service, table, checkout_id):
        return self.rows(service, f"SELECT * FROM {table} WHERE checkout_id={literal(checkout_id)}")

    def force_due(self, service, table, checkout_id):
        self.wait("unclaimed controlled retry", lambda: bool(self.queue(service, table, checkout_id))
                  and self.queue(service, table, checkout_id)[0]["claim_token"] is None)
        self.sql(service, f"UPDATE {table} SET next_attempt_at=CURRENT_TIMESTAMP WHERE checkout_id={literal(checkout_id)} AND status='PENDING' AND claim_token IS NULL;")

    def machine_token(self, caller, scope):
        secret = self.credentials[caller.upper() + "_SERVICE_CLIENT_SECRET"]
        basic = base64.b64encode((urllib.parse.quote(caller + "-service", safe="") + ":" +
                                  urllib.parse.quote(secret, safe="")).encode()).decode()
        form = urllib.parse.urlencode({"grant_type": "client_credentials", "scope": scope})
        config = f'url="http://identity-service:8080/oauth2/token"\nsilent\nshow-error\nfail\nmax-time=15\nheader="Authorization: Basic {basic}"\ndata="{form}"'
        result = self.compose("exec", "-T", "api-gateway", "curl", "--config", "-", stdin=config)
        return json.loads(result.stdout)["access_token"]

    def actor(self, label, admin=False):
        self.fixtures["actors"].append(label)
        self.save_journal()
        email = f"e2e-{self.run_id}-{label}@example.test"
        password = secrets.token_urlsafe(24)
        registered = self.api("/api/v1/auth/register", "POST", {"email": email, "password": password}, expected=201)
        if admin:
            self.sql("identity", f"UPDATE identity.user_roles SET role='ADMIN' WHERE user_id={literal(registered['id'])};")
        tokens = self.api("/api/v1/auth/login", "POST", {"email": email, "password": password})
        actor = {**tokens, "id": registered["id"], "email": email, "password": password}
        self.actors.append(actor)
        return actor

    def login(self, actor):
        actor.update(self.api("/api/v1/auth/login", "POST", {"email": actor["email"], "password": actor["password"]}))

    def product(self, label, stock):
        slug = f"e2e-{self.run_id}-{label}"
        self.fixtures["categorySlugs"].append(slug)
        sku = f"E2E-{self.run_id}-{label}"
        self.fixtures["skus"].append(sku)
        self.save_journal()
        category = self.api("/api/v1/categories", "POST", {"name": "System category", "slug": slug}, self.admin, 201)
        product = self.api("/api/v1/products", "POST", {"categoryId": category["id"], "sku": sku,
                           "name": "System product", "slug": slug, "description": None,
                           "price": "12.3400", "currency": "RON"}, self.admin, 201)
        self.api("/api/v1/inventory-items", "POST", {"productId": product["id"], "initialOnHandQuantity": stock}, self.admin, 201)
        return product

    def checkout(self, actor, product, label, expected=201, quantity=1):
        cart = self.api("/api/v1/carts", "POST", {}, actor, 201)
        self.api(f"/api/v1/carts/{cart['id']}/items", "POST", {"productId": product["id"], "quantity": quantity}, actor)
        key = f"e2e-{self.run_id}-{label}"
        self.fixtures["keys"].append(key)
        self.save_journal()
        correlation = f"e2e-{uuid.uuid4().hex}"
        response = self.api("/api/v1/checkouts", "POST", {"cartId": cart["id"]}, actor, expected,
                            {"Idempotency-Key": key, "X-Correlation-Id": correlation})
        flow = {"actor": actor, "product": product, "cart": cart["id"], "key": key,
                "correlation": correlation, "response": response, "quantity": quantity}
        if expected == 201:
            flow.update({"id": response["checkoutId"], "order": response["orderId"], "payment": response["paymentAttemptId"],
                         "intent": response["stripePaymentIntentId"], "event": "evt_system_" + uuid.uuid4().hex})
        else:
            flow["id"] = self.rows("checkout", "SELECT id FROM checkout.checkout_sessions WHERE idempotency_key=" + literal(key))[0]["id"]
        self.flows.append(flow)
        return flow

    def public_state(self, flow):
        status, body, _, _ = request(self.gateway + "/api/v1/checkouts/" + flow["id"],
                                     headers={"Authorization": "Bearer " + flow["actor"]["accessToken"]})
        self.last_observation = "Checkout read HTTP " + str(status)
        if status in [500, 502, 503, 504]:
            return "UNAVAILABLE"
        require(status == 200, "Owned Checkout read returned HTTP " + str(status))
        self.last_observation += "; business state " + body["status"]
        return body["status"]

    def notification(self, flow):
        return self.queue("notification", "notification.order_confirmations", flow["id"])

    def payment_event(self, flow):
        return self.queue("payment", "payment.payment_outbox", flow["id"])

    def completion_event(self, flow):
        return self.queue("checkout", "checkout.notification_outbox", flow["id"])

    def webhook(self, flow, failed=False):
        require(not self.external, "Synthetic webhook is prohibited in the external-provider mode")
        status, intent = self.network("api-gateway", "stripe-fixture", "/v1/payment_intents/" + flow["intent"],
                                      token=self.env["STRIPE_SECRET_KEY"], port=19090)
        require(status == 200, "Provider fixture lost the expected intent")
        # Omit even the synthetic client secret from a webhook that does not need it.
        intent.pop("client_secret", None)
        intent["status"] = "requires_payment_method" if failed else "succeeded"
        intent["amount_received"] = 0 if failed else intent["amount"]
        event = {"object": "event", "id": flow["event"], "type": "payment_intent.payment_failed" if failed else "payment_intent.succeeded",
                 "api_version": self.api_version, "created": int(time.time()), "livemode": False, "data": {"object": intent}}
        self.post_signed_event(event)

    def post_signed_event(self, event):
        encoded = json.dumps(event, separators=(",", ":")).encode()
        timestamp = str(int(time.time()))
        digest = hmac.new(self.env["STRIPE_WEBHOOK_SECRET"].encode(), timestamp.encode() + b"." + encoded, hashlib.sha256).hexdigest()
        req = urllib.request.Request("http://127.0.0.1:28086/api/v1/payments/stripe/webhook", encoded,
                                     {"Content-Type": "application/json", "Stripe-Signature": f"t={timestamp},v1={digest}"}, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=30) as response:
                require(response.status == 200, "Signed success webhook was not acknowledged")
        except urllib.error.HTTPError as failure:
            raise Failure(f"Signed webhook returned HTTP {failure.code}; body withheld") from failure

    def sent(self, flow):
        rows = self.notification(flow)
        return bool(rows) and rows[0]["status"] == "SENT"

    def wait_sent(self, flow):
        self.wait("durable Notification SENT for " + flow["id"], lambda: self.sent(flow), seconds=180)

    def mail(self, flow):
        status, inbox, _, _ = request(self.mailpit + "/api/v1/messages?limit=100")
        require(status == 200, "Mailpit inbox unavailable")
        matches = []
        for summary in inbox["messages"]:
            _, message, _, _ = request(self.mailpit + "/api/v1/message/" + summary["ID"])
            if flow["order"] in message["Text"]:
                require(message["Subject"] == "Your CommerceCore order is confirmed", "Unexpected confirmation subject")
                require([entry["Address"] for entry in message["To"]] == [flow["actor"]["email"]], "Unexpected confirmation recipient")
                require("completed successfully" in message["Text"], "Confirmation omitted completion fact")
                matches.append(summary["ID"])
        return matches

    def assert_completed(self, flow, notification=True, expected_cart=None):
        actor = flow["actor"]
        for path in ["/api/v1/checkouts/" + flow["id"], "/api/v1/payments/" + flow["payment"],
                     "/api/v1/orders/" + flow["order"], "/api/v1/carts/" + flow["cart"]]:
            def accessible():
                status = request(self.gateway + path, headers={"Authorization": "Bearer " + actor["accessToken"]})[0]
                self.last_observation = "GET " + path + " HTTP " + str(status)
                require(status in [200, 500, 502, 503, 504], "Owned public route returned HTTP " + str(status))
                return status == 200
            self.wait("owned public route recovers after restart: " + path, accessible, seconds=90)
        require(self.public_state(flow) == "COMPLETED", "Checkout is not COMPLETED")
        payment = self.api("/api/v1/payments/" + flow["payment"], actor=actor)
        order = self.api("/api/v1/orders/" + flow["order"], actor=actor)
        cart = self.api("/api/v1/carts/" + flow["cart"], actor=actor)
        require(payment["status"] == "SUCCEEDED" and order["status"] == "PAID", "Paid state is inconsistent")
        expected_amount = Decimal("12.3400") * flow.get("quantity", 1)
        require(payment["amount"] == expected_amount and order["totalAmount"] == expected_amount, "Authoritative amount changed")
        require(order["items"][0]["productId"] == flow["product"]["id"] and
                order["items"][0]["unitPrice"] == Decimal("12.3400"), "Immutable order snapshot changed")
        require({item["productId"]: item["quantity"] for item in cart["items"]} == (expected_cart or {}),
                "Completed purchase changed unexpected Cart quantities")
        lines = self.rows("checkout", "SELECT reservation_id FROM checkout.checkout_lines WHERE checkout_id=" + literal(flow["id"]))
        reservation = self.rows("inventory", "SELECT * FROM inventory.inventory_reservations WHERE id=" + literal(lines[0]["reservation_id"]))
        require(len(reservation) == 1 and reservation[0]["status"] == "COMMITTED", "Inventory reservation not committed")
        stock = self.api("/api/v1/inventory-items/" + flow["product"]["id"], actor=self.admin)
        require(stock["availableQuantity"] >= 0 and stock["reservedQuantity"] >= 0, "Completed flow has invalid stock")
        counts = [self.sql("order", "SELECT count(*) FROM orders.orders WHERE checkout_id=" + literal(flow["id"]) + ";"),
                  self.sql("payment", "SELECT count(*) FROM payment.payment_attempts WHERE checkout_id=" + literal(flow["id"]) + ";"),
                  self.sql("cart", "SELECT count(*) FROM cart.cart_consumptions WHERE checkout_id=" + literal(flow["id"]) + ";")]
        require(counts == ["1", "1", "1"], "Duplicate order/payment/Cart consumption")
        self.wait("Payment source delivery recorded for " + flow["id"],
                  lambda: len(self.payment_event(flow)) == 1 and self.payment_event(flow)[0]["status"] == "DELIVERED")
        if notification:
            require(len(self.completion_event(flow)) == 1 and self.completion_event(flow)[0]["status"] == "DELIVERED", "Source confirmation not durably delivered")
            require(len(self.notification(flow)) == 1 and self.sent(flow), "Logical confirmation not SENT")

    def prometheus(self, expression):
        status, body, _, _ = request("http://127.0.0.1:29090/api/v1/query?" + urllib.parse.urlencode({"query": expression}))
        require(status == 200 and body["status"] == "success", "Prometheus query failed")
        return body["data"]["result"]

    def target(self, service, up):
        result = self.prometheus('up{job="' + service + '"}')
        return len(result) == 1 and int(Decimal(result[0]["value"][1])) == int(up)

    def observed_retry(self, metric):
        def incremented():
            samples = self.prometheus(metric + '{outcome="retryable_failure"}')
            return any(Decimal(sample["value"][1]) > 0 for sample in samples)
        self.wait("Prometheus retry counter " + metric, incremented, seconds=45)

    def monitoring(self):
        self.wait("nine application targets UP", lambda: len(self.prometheus("up == 1")) == 9, seconds=90)
        username = self.credentials.get("GRAFANA_ADMIN_USER", "admin")
        password = self.credentials["GRAFANA_ADMIN_PASSWORD"]
        headers = {"Authorization": "Basic " + base64.b64encode((username + ":" + password).encode()).decode()}
        status, body, _, _ = request("http://127.0.0.1:23000/api/datasources/uid/commercecore-prometheus/health", headers=headers)
        require(status == 200 and body["status"] == "OK", "Grafana datasource unhealthy")
        status, body, _, _ = request("http://127.0.0.1:23000/api/dashboards/uid/commercecore-overview", headers=headers)
        require(status == 200 and body["meta"]["provisioned"] and len(body["dashboard"]["panels"]) == 11, "Grafana dashboard provisioning changed")
        now = int(time.time() * 1000)
        for panel in body["dashboard"]["panels"]:
            queries = [{"refId": target["refId"], "expr": target["expr"], "instant": True, "range": False,
                        "intervalMs": 15000, "maxDataPoints": 100,
                        "datasource": {"type": "prometheus", "uid": "commercecore-prometheus"}} for target in panel["targets"]]
            status, response, _, _ = request("http://127.0.0.1:23000/api/ds/query", "POST",
                                             {"from": str(now - 900000), "to": str(now), "queries": queries}, headers)
            require(status == 200 and all(not item.get("error") for item in response["results"].values()),
                    "Grafana query failed for panel " + str(panel["id"]))
            require(any(frame.get("data", {}).get("values") for item in response["results"].values()
                        for frame in item.get("frames", [])), "Grafana panel returned no data: " + str(panel["id"]))
        require(bool(self.prometheus("commercecore_notifications_results_total")), "Notification meters missing")

    def log_privacy(self):
        services = APPS + ["mailpit"] + ([] if self.external else ["stripe-fixture"])
        captured = self.compose("logs", "--no-color", "--no-log-prefix", *services)
        logs = captured.stdout + captured.stderr
        private_values = [value for name, value in {**self.credentials, **self.env}.items()
                          if re.search("PASSWORD|SECRET", name) and len(value) >= 12]
        private_values += self.private_values
        for actor in self.actors:
            private_values += [actor["email"], actor["password"], actor["accessToken"], actor["refreshToken"]]
        private_values += [flow["response"]["clientSecret"] for flow in self.flows
                           if flow.get("response", {}).get("clientSecret")]
        require(not any(value in logs for value in private_values), "Sensitive configured value found in application logs; content withheld")
        require(not re.search(r"eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+|-----BEGIN (?:RSA )?PRIVATE KEY-----|(?:Bearer|Basic)\s+[A-Za-z0-9._+/=-]{12,}", logs),
                "Credential pattern found in application logs; content withheld")
        require("Your checkout has completed successfully" not in logs, "Email body found in logs")
        return logs

    def review_failure_logs(self):
        logs = self.log_privacy()
        for event in ["payment_outbox_delivery_failed", "checkout_notification_delivery_failed", "notification_delivery_failed"]:
            require(event in logs, "Missing structured retry diagnostic: " + event)

    def failure_diagnostics(self):
        captured = self.compose("logs", "--tail", "30", "--no-color", "--no-log-prefix", "postgres", *APPS, check=False)
        logs = captured.stdout + captured.stderr
        for pattern in ["password authentication failed", "bad interpreter", "Permission denied", "OutOfMemoryError"]:
            if pattern in logs:
                print("INFO infrastructure diagnostic:", pattern, flush=True)
        classes = set()
        for line in logs.splitlines():
            try:
                entry = json.loads(line)
            except ValueError:
                continue
            error = entry.get("error", {})
            kind = error.get("type") or entry.get("error.type")
            if kind and re.fullmatch(r"[A-Za-z0-9_.$]+", kind):
                classes.add(kind)
            stack = error.get("stack_trace", "") or entry.get("error.stack_trace", "")
            classes.update(re.findall(r"Caused by: ([A-Za-z0-9_.$]+):", stack))
        if classes:
            print("INFO observed exception classes:", ", ".join(sorted(classes)), flush=True)

    def setup(self):
        require(b"\r" not in (ROOT / "infrastructure/postgres/init-databases.sh").read_bytes(),
                "PostgreSQL bootstrap requires LF; re-checkout the script using repository .gitattributes")
        self.compose("config", "--quiet")
        print("INFO Compose configuration valid", flush=True)
        default = [self.docker, "compose", "--project-name", "commercecore", "-f", str(ROOT / "compose.yaml")]
        output = self.execute(default + ["ps", "--services", "--status", "running"], environment=self.original_env).stdout
        self.default_services = output.split()
        to_pause = [service for service in self.default_services if service != "mailpit"]
        require(not to_pause or self.args.pause_default_stack,
                "Normal CommerceCore is running; explicitly pass --pause-default-stack or stop it first")
        if to_pause:
            self.paused_default = True
            # Normal Mailpit is ephemeral; leave its process/inbox untouched.
            self.execute(default + ["stop", *to_pause], timeout=120, environment=self.original_env)
        self.stack_started = True
        self.compose("up", "-d", "--wait", "--wait-timeout", "300", timeout=360)
        print("INFO isolated containers passed Compose health checks", flush=True)
        postgres_id = self.compose("ps", "-q", "postgres").stdout.strip()
        mounts = json.loads(self.execute([self.docker, "inspect", "--format", "{{json .Mounts}}", postgres_id]).stdout)
        require(any(mount.get("Destination") == "/var/lib/postgresql/data" and
                    mount.get("Name", "").startswith(self.project + "_") for mount in mounts),
                "Refusing to operate on a non-isolated PostgreSQL volume")
        count = 13 if self.external else 14
        states = [json.loads(line) for line in self.compose("ps", "--format", "json").stdout.splitlines()]
        require(len(states) == count and all(row["State"] == "running" and row["Health"] == "healthy" for row in states), "Isolated stack not healthy")
        if not self.external:
            status, info = self.network("api-gateway", "stripe-fixture", "/health", port=19090)
            require(status == 200, "External protocol fixture not healthy")
            self.api_version = info["apiVersion"]
        self.wait("isolated Gateway reachable", lambda: request(self.gateway + "/api/v1/products")[0] == 200)

    def user_security(self):
        actor = self.actor("auth")
        original = actor["refreshToken"]
        rotated = self.api("/api/v1/auth/refresh", "POST", {"refreshToken": original})
        require(rotated["refreshToken"] != original, "Refresh credential did not rotate")
        self.api("/api/v1/auth/refresh", "POST", {"refreshToken": original}, expected=401)
        self.api("/api/v1/auth/refresh", "POST", {"refreshToken": rotated["refreshToken"]}, expected=401)
        self.login(actor)
        self.api("/api/v1/auth/logout", "POST", {"refreshToken": actor["refreshToken"]}, expected=204)
        self.api("/api/v1/auth/refresh", "POST", {"refreshToken": actor["refreshToken"]}, expected=401)
        require(self.api("/api/v1/auth/me", actor=actor)["id"] == actor["id"], "Access-JWT lifetime changed after logout")

    def customer_setup(self):
        self.admin = self.actor("admin", admin=True)
        self.buyer = self.actor("buyer")
        self.other = self.actor("other")
        require(self.api("/api/v1/auth/me", actor=self.buyer)["id"] == self.buyer["id"], "Identity subject changed")
        self.api("/api/v1/products")
        self.api("/api/v1/carts", "POST", {}, expected=401)
        self.api("/api/v1/categories", "POST", {"name": "Forbidden", "slug": "unused"}, self.buyer, 403)
        for path in ["/internal/v1/orders/unknown", "/internal/v1/notification-events/unknown",
                     "/internal/v1/users/unknown/notification-contact", "/api/v1/notifications"]:
            self.api(path, actor=self.buyer, expected=403)
        self.api("/oauth2/token", "POST", {}, self.buyer, 403)

    def initiation_checks(self, flow):
        response = self.api("/api/v1/checkouts", "POST", {"cartId": flow["cart"]}, self.buyer, 200,
                            {"Idempotency-Key": flow["key"]})
        require(response["checkoutId"] == flow["id"] and response["paymentAttemptId"] == flow["payment"], "Idempotency replay allocated new identities")
        self.api("/api/v1/checkouts", "POST", {"cartId": str(uuid.uuid4())}, self.buyer, 409,
                 {"Idempotency-Key": flow["key"]})
        for actor in [self.other, self.admin]:
            for path in ["/api/v1/carts/" + flow["cart"], "/api/v1/checkouts/" + flow["id"],
                         "/api/v1/orders/" + flow["order"], "/api/v1/payments/" + flow["payment"]]:
                self.api(path, actor=actor, expected=404)
        logs = self.compose("logs", "--no-color", "api-gateway", "checkout-service", "cart-service", "catalog-service").stdout
        for service in ["api-gateway", "checkout-service", "cart-service", "catalog-service"]:
            require(any(flow["correlation"] in line and service in line for line in logs.splitlines()),
                    "Synchronous correlation missing in " + service)

    def deterministic(self):
        with self.scenario("isolated stack readiness and database boundaries"):
            self.setup()
            for service in ["identity", "catalog", "inventory", "cart", "checkout", "order", "payment", "notification"]:
                owner = self.sql(service, "SELECT current_user||':'||current_database();")
                require(owner == service + "_user:commercecore_" + service, "Wrong database/role for " + service)
        with self.scenario("real customer registration, refresh rotation, reuse and logout"):
            self.user_security()
            self.customer_setup()
        with self.scenario("public Catalog, owned Cart and authoritative Checkout initiation"):
            product = self.product("journey", 4)
            main = self.checkout(self.buyer, product, "main")
            require(self.public_state(main) == "PAYMENT_PENDING", "Checkout did not reach legitimate payment stage")
            require(main["intent"].startswith("pi_system"), "The deterministic run contacted a non-fixture provider")
        with self.scenario("idempotency, conflicting key, USER/ADMIN ownership and correlation"):
            self.initiation_checks(main)
        with self.scenario("Checkout down preserves verified payment and pending Payment outbox"):
            self.compose("stop", "checkout-service")
            self.wait("Checkout scrape DOWN", lambda: self.target("checkout-service", False), seconds=45)
            self.webhook(main)
            self.wait("Payment outbox retry", lambda: bool(self.payment_event(main)) and
                      self.payment_event(main)[0]["attempt_count"] >= 1 and
                      self.payment_event(main)[0]["claim_token"] is None)
            require(self.payment_event(main)[0]["status"] == "PENDING", "Payment event falsely delivered")
            self.observed_retry("commercecore_payment_outbox_results_total")
            require(self.api("/api/v1/payments/" + main["payment"], actor=self.buyer)["status"] == "SUCCEEDED", "Verified payment lost")
            require(self.api("/api/v1/orders/" + main["order"], actor=self.buyer)["status"] == "CREATED", "Order finalized with Checkout down")
            require(self.api("/api/v1/carts/" + main["cart"], actor=self.buyer)["items"], "Cart consumed with Checkout down")
        with self.scenario("Payment process restart retains pending outbox and attempts"):
            before = self.payment_event(main)[0]
            self.compose("restart", "payment-service")
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "payment-service", timeout=210)
            after = self.payment_event(main)[0]
            require(after["id"] == before["id"] and after["attempt_count"] >= before["attempt_count"] and after["status"] == "PENDING", "Payment outbox lost on restart")
            self.compose("stop", "payment-service")
        with self.scenario("crash after real claim and lost fulfillment response recover through lease"):
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "checkout-service", timeout=210)
            self.compose("pause", "checkout-service")
            self.force_due("payment", "payment.payment_outbox", main["id"])
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "payment-service", timeout=210)
            claimed = {}
            def active_claim():
                row = self.payment_event(main)[0]
                if row["claim_token"] is None:
                    return False
                claimed.update(row)
                return True
            self.wait("in-flight Payment claim", active_claim, seconds=45, interval=0.2)
            self.compose("kill", "-s", "SIGKILL", "payment-service")
            require(self.payment_event(main)[0]["claim_token"] == claimed["claim_token"], "Crash did not preserve active claim")
            self.compose("stop", "notification-service", "mailpit")
            self.compose("unpause", "checkout-service")
            self.wait("accepted callback completed after sender crash", lambda: self.public_state(main) == "COMPLETED")
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "payment-service", timeout=210)
            self.wait("original 60-second lease recovery", lambda: self.payment_event(main)[0]["status"] == "DELIVERED", seconds=100)
            require(self.payment_event(main)[0]["attempt_count"] > claimed["attempt_count"], "Expired claim not retried")
            self.assert_completed(main, notification=False)
        with self.scenario("Notification down isolates completed commerce and Checkout outbox"):
            self.wait("source notification retry", lambda: bool(self.completion_event(main)) and
                      self.completion_event(main)[0]["attempt_count"] >= 1)
            require(self.completion_event(main)[0]["status"] == "PENDING" and not self.notification(main), "Notification outage lost its source event")
            self.observed_retry("commercecore_checkout_notification_outbox_results_total")
            self.assert_completed(main, notification=False)
            self.wait("Notification scrape DOWN", lambda: self.target("notification-service", False), seconds=45)
        with self.scenario("Checkout restart retains pending notification outbox"):
            before = self.completion_event(main)[0]["id"]
            self.compose("restart", "checkout-service")
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "checkout-service", timeout=210)
            require(self.completion_event(main)[0]["id"] == before and self.public_state(main) == "COMPLETED", "Completion/source event lost on restart")
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "notification-service", timeout=210)
            self.force_due("checkout", "checkout.notification_outbox", main["id"])
        with self.scenario("SMTP outage preserves durable notification and application health"):
            self.wait("durable ingest and SMTP attempt", lambda: bool(self.notification(main)) and
                      self.notification(main)[0]["attempt_count"] >= 1 and self.notification(main)[0]["claim_token"] is None)
            require(self.notification(main)[0]["status"] == "PENDING", "SMTP outage was marked SENT")
            self.observed_retry("commercecore_notifications_results_total")
            require(self.completion_event(main)[0]["status"] == "DELIVERED" and self.health("notification-service") == 200, "Durable acceptance/SMTP health semantics broken")
            self.assert_completed(main, notification=False)
        with self.scenario("cached machine credentials work while Identity is down"):
            # Refresh customer sessions before a bounded outage; no production TTL is changed.
            for actor in [self.buyer, self.other, self.admin]:
                self.login(actor)
            cached = self.checkout(self.buyer, product, "cached-token")
            self.compose("stop", "identity-service")
            replay = self.api("/api/v1/checkouts", "POST", {"cartId": cached["cart"]}, self.buyer, 200,
                              {"Idempotency-Key": cached["key"]})
            require(replay["checkoutId"] == cached["id"] and self.public_state(cached) == "PAYMENT_PENDING",
                    "Cached machine identity did not support legitimate payment initialization replay")
            self.force_due("notification", "notification.order_confirmations", main["id"])
            self.wait("contact outage retry", lambda: self.notification(main)[0]["claim_token"] is None and
                      self.notification(main)[0]["last_error"] is not None and "Identity" in self.notification(main)[0]["last_error"])
        with self.scenario("Notification starts before Identity and fresh token acquisition fails closed"):
            before = self.notification(main)[0]["attempt_count"]
            self.compose("restart", "notification-service")
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "notification-service", timeout=210)
            self.force_due("notification", "notification.order_confirmations", main["id"])
            self.wait("fresh machine-token failure", lambda: self.notification(main)[0]["attempt_count"] > before and
                      self.notification(main)[0]["claim_token"] is None)
            require(self.notification(main)[0]["status"] == "PENDING" and self.health("notification-service") == 200, "Identity outage changed delivery/readiness state")
            self.assert_completed(main, notification=False)
        with self.scenario("Identity and SMTP recovery deliver one real confirmation"):
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "identity-service", "mailpit", timeout=210)
            self.force_due("notification", "notification.order_confirmations", main["id"])
            self.wait_sent(main)
            self.wait("one SMTP message", lambda: len(self.mail(main)) == 1)
            self.assert_completed(main)
        with self.scenario("duplicate signed webhook and duplicate event preserve all logical effects"):
            before_stock = self.api("/api/v1/inventory-items/" + product["id"], actor=self.admin)
            self.webhook(main)
            checkout_token = self.machine_token("checkout", "notification.internal")
            source = self.completion_event(main)[0]
            payload = {"checkoutId": source["checkout_id"], "orderId": source["order_id"],
                       "customerId": source["customer_id"], "occurredAt": source["occurred_at"]}
            status, _ = self.network("api-gateway", "notification-service", "/internal/v1/notification-events/" + source["id"], "PUT", payload, checkout_token)
            require(status == 202, "Identical durable event replay rejected")
            payment_token = self.machine_token("payment", "checkout.internal")
            require(self.network("api-gateway", "notification-service", "/internal/v1/notification-events/" + source["id"], "PUT", payload, payment_token)[0] == 403, "Payment gained Notification capability")
            require(self.network("api-gateway", "identity-service", "/internal/v1/users/" + self.buyer["id"] + "/notification-contact", token=checkout_token)[0] == 403, "Checkout gained contact capability")
            self.assert_completed(main)
            after_stock = self.api("/api/v1/inventory-items/" + product["id"], actor=self.admin)
            require(all(after_stock[field] == before_stock[field] for field in
                        ["onHandQuantity", "reservedQuantity", "availableQuantity"]), "Replay changed physical stock")
            require(len(self.mail(main)) == 1 and len(self.payment_event(main)) == 1, "Replay duplicated message/outbox")
            require(self.sql("payment", "SELECT count(*) FROM payment.stripe_webhook_events WHERE payment_attempt_id=" + literal(main["payment"]) + ";") == "1", "Duplicate webhook ledger")
        with self.scenario("failed payment does not create successful fulfillment or confirmation"):
            self.webhook(cached, failed=True)
            require(self.api("/api/v1/payments/" + cached["payment"], actor=self.buyer)["status"] == "FAILED", "Payment decline not recorded")
            require(self.public_state(cached) == "PAYMENT_PENDING" and not self.completion_event(cached)
                    and not self.payment_event(cached) and not self.notification(cached), "Failure invented successful fulfillment")
            require(self.api("/api/v1/orders/" + cached["order"], actor=self.buyer)["status"] == "CREATED"
                    and self.api("/api/v1/carts/" + cached["cart"], actor=self.buyer)["items"],
                    "Failed payment finalized an order or consumed its Cart")
        with self.scenario("local cancellation cannot invalidate a checkout-linked order"):
            self.api("/api/v1/orders/" + cached["order"] + "/cancel", "POST", actor=self.buyer, expected=409)
            require(self.api("/api/v1/orders/" + cached["order"], actor=self.buyer)["status"] == "CREATED",
                    "Local cancellation changed a checkout-linked order")
        with self.scenario("same Intent recovers a decline and success survives delayed distinct events"):
            resumed = self.api("/api/v1/checkouts", "POST", {"cartId": cached["cart"]}, self.buyer,
                               headers={"Idempotency-Key": cached["key"]})
            require(resumed["stripePaymentIntentId"] == cached["intent"] and resumed["paymentAttemptId"] == cached["payment"],
                    "Decline retry replaced its payment identity")
            cached["event"] = "evt_system_" + uuid.uuid4().hex
            self.webhook(cached)
            self.wait_sent(cached)
            self.assert_completed(cached)
            self.webhook({**cached, "event": "evt_system_" + uuid.uuid4().hex}, failed=True)
            self.webhook({**cached, "event": "evt_system_" + uuid.uuid4().hex})
            self.assert_completed(cached)
            require(len(self.mail(cached)) == 1, "Distinct provider events duplicated confirmation mail")
        for change in ["removed", "readded", "reduced", "increased", "restored", "unrelated"]:
            with self.scenario("paid checkout preserves post-snapshot Cart edit: " + change):
                purchased = self.product("cart-" + change, 5)
                edited = self.checkout(self.buyer, purchased, "cart-" + change, quantity=3 if change == "reduced" else 1)
                item_path = "/api/v1/carts/" + edited["cart"] + "/items/" + purchased["id"]
                if change in ["removed", "readded"]:
                    self.api(item_path, "DELETE", actor=self.buyer, expected=204)
                if change == "readded":
                    self.api("/api/v1/carts/" + edited["cart"] + "/items", "POST",
                             {"productId": purchased["id"], "quantity": 1}, self.buyer)
                if change == "increased":
                    self.api("/api/v1/carts/" + edited["cart"] + "/items", "POST",
                             {"productId": purchased["id"], "quantity": 2}, self.buyer)
                if change == "reduced":
                    self.api(item_path, "PUT", {"quantity": 1}, self.buyer)
                if change == "restored":
                    self.api(item_path, "PUT", {"quantity": 2}, self.buyer)
                    self.api(item_path, "PUT", {"quantity": 1}, self.buyer)
                if change == "unrelated":
                    later = self.product("later-cart", 1)
                    self.api("/api/v1/carts/" + edited["cart"] + "/items", "POST",
                             {"productId": later["id"], "quantity": 1}, self.buyer)
                contents = self.api("/api/v1/carts/" + edited["cart"], actor=self.buyer)["items"]
                expected = {item["productId"]: item["quantity"] for item in contents
                            if change != "unrelated" or item["productId"] != purchased["id"]}
                self.webhook(edited)
                self.wait_sent(edited)
                self.assert_completed(edited, expected_cart=expected)
                self.webhook(edited)
                self.assert_completed(edited, expected_cart=expected)
        with self.scenario("two concurrent customer checkouts cannot oversell one unit"):
            limited = self.product("limited", 1)
            with ThreadPoolExecutor(max_workers=2) as executor:
                futures = [executor.submit(self.checkout_race, actor, limited, label) for actor, label in
                           [(self.buyer, "race-a"), (self.other, "race-b")]]
                competitors = [future.result(timeout=60) for future in futures]
            require(sorted(flow["httpStatus"] for flow in competitors) == [201, 409], "Limited stock did not produce exactly one reserved checkout")
            winner = next(flow for flow in competitors if flow["httpStatus"] == 201)
            stock = self.api("/api/v1/inventory-items/" + limited["id"], actor=self.admin)
            require(stock["availableQuantity"] == 0 and stock["reservedQuantity"] == 1, "Stock oversold")
            loser = next(flow for flow in competitors if flow["httpStatus"] == 409)
            require(not self.rows("order", "SELECT id FROM orders.orders WHERE checkout_id=" + literal(loser["id"])) and
                    not self.rows("payment", "SELECT id FROM payment.payment_attempts WHERE checkout_id=" + literal(loser["id"])), "Losing checkout created phantom order/payment")
            self.webhook(winner)
            self.wait_sent(winner)
            self.assert_completed(winner)
        with self.scenario("PostgreSQL outage restores persistence, health and pending work"):
            pgflow = self.checkout(self.buyer, product, "postgres")
            self.compose("stop", "notification-service")
            self.webhook(pgflow)
            self.wait("completion before DB outage", lambda: self.public_state(pgflow) == "COMPLETED")
            self.wait("pending source event", lambda: bool(self.completion_event(pgflow)))
            self.compose("stop", "postgres")
            status, problem, raw, headers = request(self.gateway + "/api/v1/products", timeout=45)
            print("INFO PostgreSQL outage Catalog response HTTP", status, flush=True)
            # Gateway's response deadline can expire before Hikari's connection wait.
            require(status in [500, 503, 504], "DB-dependent Catalog did not fail safely: HTTP " + str(status))
            if status == 504:
                require(isinstance(problem, dict) and problem.get("status") == 504 and any(name.lower() == "content-type" and
                        value.startswith("application/problem+json") for name, value in headers.items()),
                        "Gateway timeout did not use safe ProblemDetail")
            require(b"jdbc:" not in raw and b"SELECT " not in raw, "Database details exposed in error response")
            require(self.health("catalog-service") == 503, "Database outage not reflected in health")
            self.compose("up", "-d", "--wait", "--wait-timeout", "120", "postgres", timeout=150)
            self.wait("Catalog connectivity recovery", lambda: request(self.gateway + "/api/v1/products")[0] == 200)
            require(self.public_state(pgflow) == "COMPLETED" and self.completion_event(pgflow)[0]["status"] == "PENDING", "DB outage lost completed/pending state")
            self.compose("up", "-d", "--wait", "--wait-timeout", "180", "notification-service", timeout=210)
            self.force_due("checkout", "checkout.notification_outbox", pgflow["id"])
            self.wait_sent(pgflow)
            self.assert_completed(pgflow)
        with self.scenario("whole-stack restart retains SENT/PENDING state and owned commercial records"):
            pending = self.checkout(self.buyer, product, "stack-restart")
            self.compose("stop", "mailpit")
            self.webhook(pending)
            self.wait("pending notification before restart", lambda: bool(self.notification(pending)) and
                      self.notification(pending)[0]["attempt_count"] >= 1 and self.notification(pending)[0]["claim_token"] is None)
            self.compose("stop", "notification-service")
            attempt = self.notification(pending)[0]["attempt_count"]
            delivered_attempts = (self.payment_event(main)[0]["attempt_count"],
                                  self.completion_event(main)[0]["attempt_count"],
                                  self.notification(main)[0]["attempt_count"])
            # Hold only this fixture's retry schedule to make persisted PENDING observable after boot.
            self.sql("notification", "UPDATE notification.order_confirmations SET next_attempt_at=CURRENT_TIMESTAMP+interval '1 hour' WHERE checkout_id=" + literal(pending["id"]) + " AND claim_token IS NULL;")
            self.review_failure_logs()
            self.compose("down")
            self.compose("up", "-d", "--wait", "--wait-timeout", "300", timeout=360)
            require(self.sent(main) and self.notification(pending)[0]["status"] == "PENDING" and
                    self.notification(pending)[0]["attempt_count"] == attempt, "SENT/PENDING state lost on stack restart")
            self.login(self.buyer)
            self.login(self.admin)
            self.assert_completed(main)
            require(delivered_attempts == (self.payment_event(main)[0]["attempt_count"],
                                           self.completion_event(main)[0]["attempt_count"],
                                           self.notification(main)[0]["attempt_count"]), "Delivered work was normally redelivered after restart")
            require(not self.mail(main), "Already SENT message resent after inbox restart")
            self.force_due("notification", "notification.order_confirmations", pending["id"])
            self.wait_sent(pending)
            self.wait("recovered pending SMTP message", lambda: len(self.mail(pending)) == 1)
            self.assert_completed(pending)
        with self.scenario("restored monitoring, low-cardinality retry metrics and private logs"):
            self.monitoring()
            self.log_privacy()

    def checkout_race(self, actor, product, label):
        # Only the two HTTP requests run concurrently; fixture intent is journalled before submission.
        cart = self.api("/api/v1/carts", "POST", {}, actor, 201)
        self.api(f"/api/v1/carts/{cart['id']}/items", "POST", {"productId": product["id"], "quantity": 1}, actor)
        key = f"e2e-{self.run_id}-{label}"
        self.fixtures["keys"].append(key)
        self.save_journal()
        status, response, _, _ = request(self.gateway + "/api/v1/checkouts", "POST", {"cartId": cart["id"]},
                                        {"Authorization": "Bearer " + actor["accessToken"], "Idempotency-Key": key})
        require(status in [201, 409], "Unexpected concurrent checkout response")
        identifier = self.rows("checkout", "SELECT id FROM checkout.checkout_sessions WHERE idempotency_key=" + literal(key))[0]["id"]
        flow = {"id": identifier, "actor": actor, "product": product, "cart": cart["id"], "httpStatus": status}
        if status == 201:
            flow.update({"order": response["orderId"], "payment": response["paymentAttemptId"],
                         "intent": response["stripePaymentIntentId"], "event": "evt_system_" + uuid.uuid4().hex})
        self.flows.append(flow)
        return flow

    def cleanup(self):
        require(self.fixtures["runId"] == self.run_id, "Cleanup journal run ID mismatch")
        for field, prefix in [("keys", "e2e-"), ("categorySlugs", "e2e-"), ("skus", "E2E-")]:
            require(all(value.startswith(prefix + self.run_id + "-") for value in self.fixtures[field]),
                    "Refusing cleanup of a fixture outside this run namespace")
        if not self.fixtures["actors"] and not self.fixtures["keys"]:
            return
        # Stop only this project's asynchronous writers before exact-ID cleanup.
        self.compose("unpause", "checkout-service", check=False)
        self.compose("stop", "payment-service", "checkout-service", "notification-service")
        self.compose("up", "-d", "--wait", "--wait-timeout", "120", "postgres", timeout=150)
        emails = [f"e2e-{self.run_id}-{label}@example.test" for label in self.fixtures["actors"]]
        users = [row["id"] for row in self.rows("identity", "SELECT id FROM identity.users WHERE normalized_email IN (" + csv(emails) + ")")]
        sessions = self.rows("checkout", "SELECT id FROM checkout.checkout_sessions WHERE idempotency_key IN (" + csv(self.fixtures["keys"]) + ")")
        checkouts = [row["id"] for row in sessions]
        reservations = [row["reservation_id"] for row in self.rows("checkout", "SELECT reservation_id FROM checkout.checkout_lines WHERE checkout_id IN (" + csv(checkouts) + ")")]
        orders = [row["id"] for row in self.rows("order", "SELECT id FROM orders.orders WHERE checkout_id IN (" + csv(checkouts) + ")")]
        payments = [row["id"] for row in self.rows("payment", "SELECT id FROM payment.payment_attempts WHERE checkout_id IN (" + csv(checkouts) + ")")]
        carts = [row["id"] for row in self.rows("cart", "SELECT id FROM cart.carts WHERE owner_user_id IN (" + csv(users) + ")")]
        products = [row["id"] for row in self.rows("catalog", "SELECT id FROM catalog.products WHERE sku IN (" + csv(self.fixtures["skus"]) + ")")]
        categories = [row["id"] for row in self.rows("catalog", "SELECT id FROM catalog.categories WHERE slug IN (" + csv(self.fixtures["categorySlugs"]) + ")")]
        # Mailpit delete with an empty ID list means delete ALL, so never submit one.
        try:
            status, inbox, _, _ = request(self.mailpit + "/api/v1/messages?limit=100", timeout=10)
            owned_mail = []
            if status == 200:
                for summary in inbox["messages"]:
                    _, message, _, _ = request(self.mailpit + "/api/v1/message/" + summary["ID"])
                    if any(order in message["Text"] for order in orders):
                        owned_mail.append(summary["ID"])
            if owned_mail:
                require(request(self.mailpit + "/api/v1/messages", "DELETE", {"IDs": owned_mail})[0] == 200, "Exact Mailpit cleanup failed")
        except (urllib.error.URLError, TimeoutError, ConnectionError):
            # A stopped Mailpit is ephemeral; down removes that process/inbox, not other data.
            pass
        self.sql("notification", "DELETE FROM notification.order_confirmations WHERE checkout_id IN (" + csv(checkouts) + ");")
        self.sql("payment", "DELETE FROM payment.payment_outbox WHERE payment_attempt_id IN (" + csv(payments) + "); DELETE FROM payment.stripe_webhook_events WHERE payment_attempt_id IN (" + csv(payments) + "); DELETE FROM payment.payment_attempts WHERE id IN (" + csv(payments) + ");")
        self.sql("order", "DELETE FROM orders.order_items WHERE order_id IN (" + csv(orders) + "); DELETE FROM orders.orders WHERE id IN (" + csv(orders) + ");")
        self.sql("cart", "DELETE FROM cart.cart_consumptions WHERE checkout_id IN (" + csv(checkouts) + "); DELETE FROM cart.cart_items WHERE cart_id IN (" + csv(carts) + "); DELETE FROM cart.carts WHERE id IN (" + csv(carts) + ");")
        self.sql("inventory", "DELETE FROM inventory.cancelled_reservation_ids WHERE reservation_id IN (" + csv(reservations) + "); DELETE FROM inventory.inventory_reservations WHERE id IN (" + csv(reservations) + "); DELETE FROM inventory.inventory_items WHERE product_id IN (" + csv(products) + ");")
        self.sql("catalog", "DELETE FROM catalog.products WHERE id IN (" + csv(products) + "); DELETE FROM catalog.categories WHERE id IN (" + csv(categories) + ");")
        self.sql("identity", "DELETE FROM identity.refresh_tokens WHERE user_id IN (" + csv(users) + "); DELETE FROM identity.refresh_families WHERE user_id IN (" + csv(users) + "); DELETE FROM identity.user_roles WHERE user_id IN (" + csv(users) + "); DELETE FROM identity.users WHERE id IN (" + csv(users) + ");")
        require(self.sql("identity", "SELECT count(*) FROM identity.users WHERE id IN (" + csv(users) + ");") == "0", "Identity fixture cleanup incomplete")
        remaining = {
            "catalog": "SELECT (SELECT count(*) FROM catalog.products WHERE sku IN (" + csv(self.fixtures["skus"]) + ")) + (SELECT count(*) FROM catalog.categories WHERE slug IN (" + csv(self.fixtures["categorySlugs"]) + "));",
            "inventory": "SELECT (SELECT count(*) FROM inventory.inventory_items WHERE product_id IN (" + csv(products) + ")) + (SELECT count(*) FROM inventory.inventory_reservations WHERE id IN (" + csv(reservations) + ")) + (SELECT count(*) FROM inventory.cancelled_reservation_ids WHERE reservation_id IN (" + csv(reservations) + "));",
            "cart": "SELECT (SELECT count(*) FROM cart.carts WHERE owner_user_id IN (" + csv(users) + ")) + (SELECT count(*) FROM cart.cart_consumptions WHERE checkout_id IN (" + csv(checkouts) + "));",
            "order": "SELECT count(*) FROM orders.orders WHERE checkout_id IN (" + csv(checkouts) + ");",
            "payment": "SELECT (SELECT count(*) FROM payment.payment_attempts WHERE checkout_id IN (" + csv(checkouts) + ")) + (SELECT count(*) FROM payment.payment_outbox WHERE checkout_id IN (" + csv(checkouts) + "));",
            "notification": "SELECT count(*) FROM notification.order_confirmations WHERE checkout_id IN (" + csv(checkouts) + ");",
        }
        for service, query in remaining.items():
            require(self.sql(service, query) == "0", service + " fixture cleanup incomplete")
        # Retain the Checkout identities needed to retry downstream cleanup until it succeeds.
        checkout_ids = csv(checkouts)
        self.sql("checkout", f"""
            BEGIN;
            DELETE FROM checkout.notification_outbox WHERE checkout_id IN ({checkout_ids});
            DELETE FROM checkout.checkout_lines WHERE checkout_id IN ({checkout_ids});
            DELETE FROM checkout.checkout_sessions WHERE id IN ({checkout_ids});
            COMMIT;
            """)
        require(self.sql("checkout", "SELECT count(*) FROM checkout.checkout_sessions WHERE id IN (" + csv(checkouts) + ");") == "0", "Checkout fixture cleanup incomplete")
        self.fixtures["cleanupCompleted"] = True
        self.save_journal()

    def finish(self):
        try:
            with self.scenario("exact fixture cleanup without deleting volumes or unrelated data"):
                self.cleanup()
        finally:
            try:
                if self.stack_started or self.args.cleanup:
                    self.compose("unpause", "checkout-service", check=False)
                    self.compose("down", timeout=180)
            finally:
                if self.paused_default:
                    default = [self.docker, "compose", "--project-name", "commercecore", "-f", str(ROOT / "compose.yaml")]
                    self.execute(default + ["start", "--wait", "--wait-timeout", "300", *self.default_services],
                                 timeout=360, environment=self.original_env)

    def prepare_stripe(self):
        key = os.environ.get("STRIPE_SECRET_KEY", "")
        require(key.startswith("sk_test_") and not key.startswith("sk_test_system_") and len(key) > 20,
                "--stripe requires an explicit real sandbox sk_test_ key in the process environment; live keys rejected")
        cli = shutil.which("stripe")
        require(bool(cli), "Stripe CLI is required for --stripe")
        self.external_key = key
        self.env["STRIPE_SECRET_KEY"] = key
        listener_env = self.original_env.copy()
        listener_env["STRIPE_API_KEY"] = key
        self.listener = subprocess.Popen([cli, "listen", "--skip-update", "--events",
                                          "payment_intent.succeeded,payment_intent.payment_failed", "--forward-to",
                                          "http://127.0.0.1:28086/api/v1/payments/stripe/webhook"],
                                         cwd=ROOT, env=listener_env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                         text=True, encoding="utf-8")

        def consume():
            for line in self.listener.stdout:
                version = re.search(r"API Version \[([^]]+)\]", line)
                secret = re.search(r"whsec_[A-Za-z0-9]+", line)
                if version:
                    self.api_version = version[1]
                if secret:
                    self.env["STRIPE_WEBHOOK_SECRET"] = secret[0]
                    self.listener_ready.set()
                # Never forward listener output: its readiness line contains a signing secret.

        self.listener_thread = threading.Thread(target=consume, daemon=True)
        self.listener_thread.start()
        require(self.listener_ready.wait(30), "Sandbox listener could not initialize; private output withheld")
        version = self.execute([self.docker, "run", "--rm", "commercecore/stripe-fixture:system-tests", "--version"]).stdout.strip()
        require(self.api_version == version, "Stripe CLI account event version differs from installed SDK; adjust sandbox configuration, not verification")

    def build_fixture(self):
        self.execute([self.docker, "image", "inspect", "commercecore/payment-service:local"], timeout=15)
        for target, image in [("payment-fixture", "commercecore/payment-service:system-tests"),
                              ("stripe-fixture", "commercecore/stripe-fixture:system-tests")]:
            self.execute([self.docker, "build", "--target", target, "--tag", image,
                          "--file", str(ASSETS / "payment-fixture" / "Dockerfile"), str(ROOT)], timeout=300)

    def stripe_request(self, path, fields=None, expected_status=200):
        require(self.external_key is not None and self.external_key.startswith("sk_test_"), "Only sandbox Stripe requests are allowed")
        data = urllib.parse.urlencode(fields).encode() if fields is not None else None
        req = urllib.request.Request("https://api.stripe.com/v1/" + path, data,
                                     {"Authorization": "Bearer " + self.external_key, "Stripe-Version": self.api_version})
        try:
            try:
                response = urllib.request.urlopen(req, timeout=30)
            except urllib.error.HTTPError as rejection:
                response = rejection
            with response:
                require(response.status == expected_status,
                        f"Stripe sandbox returned HTTP {response.status}; expected {expected_status}; body withheld")
                result = json.load(response)
        except (urllib.error.URLError, TimeoutError, ValueError) as failure:
            raise Failure("Stripe sandbox operation failed; provider details withheld; no live fallback") from failure
        require(result.get("livemode") is not True, "Live provider response rejected")
        return result

    def external_journey(self):
        with self.scenario("real Stripe sandbox listener with exact SDK event version"):
            self.prepare_stripe()
            self.setup()
        with self.scenario("real customer Checkout through the production Stripe adapter"):
            self.customer_setup()
            product = self.product("sandbox", 1)
            flow = self.checkout(self.buyer, product, "sandbox")
            require(not flow["intent"].startswith("pi_system"), "External mode accidentally selected a fixture")
            intent = self.stripe_request("payment_intents/" + flow["intent"])
            require(intent.get("livemode") is False and intent["id"] == flow["intent"]
                    and intent["amount"] == 1234 and intent["currency"] == "ron"
                    and intent["metadata"].get("paymentAttemptId") == flow["payment"]
                    and intent["metadata"].get("orderId") == flow["order"],
                    "Sandbox Intent identity or money differs from the checkout")
            provider_record = {"paymentIntentId": flow["intent"], "livemode": False,
                               "amount": intent["amount"], "currency": intent["currency"]}
            provider_report = self.directory / "provider-resources.json"
            provider_report.write_text(json.dumps(provider_record, indent=2), encoding="utf-8")
        with self.scenario("real Stripe decline leaves payment retryable without fulfillment"):
            declined = self.stripe_request("payment_intents/" + flow["intent"] + "/confirm",
                                           {"payment_method": "pm_card_visa_chargeDeclined", "return_url": self.gateway},
                                           expected_status=402)
            require(declined.get("error", {}).get("code") == "card_declined", "Expected a sandbox card decline")
            intent = self.stripe_request("payment_intents/" + flow["intent"])
            require(intent.get("livemode") is False and intent["status"] == "requires_payment_method"
                    and intent["amount_received"] == 0, "Sandbox decline unexpectedly collected funds")
            self.wait("verified sandbox decline", lambda: self.api("/api/v1/payments/" + flow["payment"], actor=self.buyer)["status"] == "FAILED")
            require(self.public_state(flow) == "PAYMENT_PENDING" and not self.payment_event(flow)
                    and self.api("/api/v1/orders/" + flow["order"], actor=self.buyer)["status"] == "CREATED"
                    and self.api("/api/v1/carts/" + flow["cart"], actor=self.buyer)["items"],
                    "Decline incorrectly fulfilled the checkout")
        with self.scenario("same checkout and real Stripe Intent recover the declined confirmation"):
            resumed = self.api("/api/v1/checkouts", "POST", {"cartId": flow["cart"]}, self.buyer,
                               headers={"Idempotency-Key": flow["key"]})
            require(resumed["stripePaymentIntentId"] == flow["intent"]
                    and resumed["paymentAttemptId"] == flow["payment"], "Sandbox retry replaced payment identity")
            confirmed = self.stripe_request("payment_intents/" + flow["intent"] + "/confirm",
                                            {"payment_method": "pm_card_visa", "return_url": self.gateway})
            require(confirmed.get("livemode") is False and confirmed["id"] == flow["intent"]
                    and confirmed["status"] == "succeeded" and confirmed["amount_received"] == 1234,
                    "Sandbox payment did not succeed with the expected identity and amount")
            provider_record["status"] = confirmed["status"]
            provider_record["recoveredAfterDecline"] = True
            provider_report.write_text(json.dumps(provider_record, indent=2), encoding="utf-8")
            self.wait_sent(flow)
            self.assert_completed(flow)
            require(len(self.mail(flow)) == 1, "Sandbox confirmation mail missing/duplicated")
        with self.scenario("replay the real provider success event without duplicate business effects"):
            events = self.stripe_request("events?" + urllib.parse.urlencode({"type": "payment_intent.succeeded", "limit": 20}))
            matching = [event for event in events["data"] if event["data"]["object"]["id"] == flow["intent"]]
            require(len(matching) == 1, "Exact sandbox success event not found")
            self.post_signed_event(matching[0])
            failures = self.stripe_request("events?" + urllib.parse.urlencode({"type": "payment_intent.payment_failed", "limit": 20}))
            declined_events = [event for event in failures["data"] if event["data"]["object"]["id"] == flow["intent"]]
            require(len(declined_events) == 1, "Exact sandbox decline event not found")
            self.post_signed_event(declined_events[0])
            self.assert_completed(flow)
            require(len(self.mail(flow)) == 1, "Provider replay duplicated mail")
        with self.scenario("sandbox system monitoring and private logs"):
            self.monitoring()
            self.log_privacy()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pause-default-stack", action="store_true", help="Temporarily stop/restore the normal commercecore project to bound memory")
    parser.add_argument("--stripe", action="store_true", help="One optional external sandbox journey; requires process sk_test_ key and Stripe CLI")
    parser.add_argument("--cleanup", metavar="RUN_UUID", help="Clean only one interrupted run's journalled fixture IDs")
    args = parser.parse_args()
    OUTPUT.mkdir(parents=True, exist_ok=True)
    lock = OUTPUT / "running.lock"
    try:
        descriptor = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    except FileExistsError:
        print("FAIL another run holds .local/system-tests/running.lock; verify its PID before removing a stale lock", flush=True)
        return 1
    with os.fdopen(descriptor, "w", encoding="utf-8") as stream:
        stream.write(str(os.getpid()) + "\n")
    suite = None
    code = 0
    try:
        suite = Suite(args)
        if args.cleanup:
            pass  # The common finally path performs the same exact cleanup on success/failure.
        elif args.stripe:
            require(os.environ.get("STRIPE_SECRET_KEY", "").startswith("sk_test_"), "--stripe requires a process sandbox key; live/absent keys rejected")
            suite.build_fixture()
            suite.external_journey()
        else:
            suite.build_fixture()
            suite.deterministic()
    except Failure as failure:
        print("FAIL", str(failure), flush=True)
        if suite and suite.stack_started:
            try:
                suite.failure_diagnostics()
            except Failure:
                print("INFO safe diagnostics unavailable; preserving the original failure", flush=True)
        code = 1
    except KeyboardInterrupt:
        print("FAIL interrupted; restoring services and cleaning only this run", flush=True)
        code = 130
    except Exception as failure:
        # Deliberate operator boundary: arbitrary provider/subprocess exceptions may contain secrets.
        print("FAIL unexpected harness error:", type(failure).__name__, "(details withheld)", flush=True)
        code = 1
    finally:
        try:
            if suite:
                suite.finish()
        except Exception as failure:
            print("FAIL cleanup/restore:", type(failure).__name__, "; use --cleanup with the run ID", flush=True)
            code = 1
        finally:
            if suite and suite.listener:
                suite.listener.terminate()
                try:
                    suite.listener.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    suite.listener.kill()
                    suite.listener.wait(timeout=5)
            lock.unlink(missing_ok=True)
    if suite:
        suite.outcome = "PASSED" if code == 0 else "FAILED"
        suite.report()
        print("Result:", suite.directory / "result.json", flush=True)
    return code


if __name__ == "__main__":
    sys.exit(main())
