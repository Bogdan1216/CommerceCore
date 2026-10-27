"""Explicit local HTTP/security probes; no scanner, fuzzing platform or live provider."""

import http.client
import json
import time
import urllib.error
import urllib.request
import uuid


def verify(suite, label, system):
    findings = []

    def observe(name, expected, actual, elapsed=None):
        allowed = expected if isinstance(expected, list) else [expected]
        findings.append({"control": name, "expected": allowed, "actual": actual,
                         "result": "PASS" if actual in allowed else "FAIL"})
        if elapsed is not None:
            findings[-1]["milliseconds"] = elapsed
        (suite.directory / "security.json").write_text(json.dumps({"runId": suite.run_id, "label": label,
            "result": "RUNNING", "controls": findings}, indent=2) + "\n", encoding="utf-8")
        print(findings[-1]["result"], name, "actual", actual, flush=True)

    def call(name, method, path, expected, body=None, actor=None, headers=None):
        supplied = dict(headers or {})
        if actor:
            supplied["Authorization"] = "Bearer " + actor["accessToken"]
        started = time.perf_counter()
        status, response, raw, received = system.request(suite.gateway + path, method, body, supplied)
        observe(name, expected, status, round((time.perf_counter() - started) * 1000, 2))
        if isinstance(response, dict):
            for field in ["accessToken", "refreshToken", "clientSecret"]:
                if response.get(field):
                    suite.private_values.append(response[field])
        if status >= 400:
            system.require(not any(value.encode() in raw for value in suite.private_values), "Private value leaked in HTTP error")
            system.require(not any(value in raw for value in [b"stackTrace", b"org.hibernate", b"PSQLException", b"jdbc:postgresql"]),
                           "Internal detail leaked in HTTP error")
        return response, {name.lower(): value for name, value in received.items()}

    def raw_call(name, payload, expected, *, path="/api/v1/auth/login", content_type="application/json", token=None, direct=False):
        headers = {} if content_type is None else {"Content-Type": content_type}
        if token:
            headers["Authorization"] = "Bearer " + token
        request = urllib.request.Request(("http://127.0.0.1:28086" if direct else suite.gateway) + path,
                                         data=payload, headers=headers, method="POST")
        try:
            response = urllib.request.urlopen(request, timeout=45)
        except urllib.error.HTTPError as failure:
            response = failure
        with response:
            observe(name, expected, response.status)
            response.read()

    suite.build_fixture()
    suite.setup()
    suite.customer_setup()
    product = suite.product("security", 1000)
    flow = suite.checkout(suite.buyer, product, "security")
    suite.initiation_checks(flow)
    for actor_name, actor in [("other USER", suite.other), ("other ADMIN", suite.admin)]:
        for resource, identifier in [("carts", flow["cart"]), ("checkouts", flow["id"]), ("orders", flow["order"]), ("payments", flow["payment"])]:
            call("BOLA " + actor_name + " " + resource, "GET", f"/api/v1/{resource}/{identifier}", 404, actor=actor)
        call("BOLA Cart add " + actor_name, "POST", f"/api/v1/carts/{flow['cart']}/items", 404,
             {"productId": product["id"], "quantity": 1}, actor)
        call("BOLA Cart quantity " + actor_name, "PUT", f"/api/v1/carts/{flow['cart']}/items/{product['id']}", 404,
             {"quantity": 2}, actor)
        call("BOLA Cart remove " + actor_name, "DELETE", f"/api/v1/carts/{flow['cart']}/items/{product['id']}", 404, actor=actor)
        call("BOLA Order cancel " + actor_name, "POST", f"/api/v1/orders/{flow['order']}/cancel", 404, actor=actor)
    call("USER cannot write Catalog", "POST", "/api/v1/categories", 403, {"name": "Denied", "slug": "denied"}, suite.buyer)
    owned_cart = suite.api("/api/v1/carts/" + flow["cart"], actor=suite.buyer)
    observe("BOLA attempts preserve Cart quantity", 1, owned_cart["items"][0]["quantity"])
    owned_order = suite.api("/api/v1/orders/" + flow["order"], actor=suite.buyer)
    observe("BOLA attempts preserve Order state", "CREATED", owned_order["status"])
    call("USER cannot manage Inventory", "POST", "/api/v1/inventory-items", 403, {}, suite.buyer)
    call("Registration cannot assign role", "POST", "/api/v1/auth/register", 400,
         {"email": suite.other["email"], "password": suite.other["password"], "role": "ADMIN"})
    call("Cart cannot assign owner", "POST", "/api/v1/carts", 400, {"ownerUserId": suite.other["id"]}, suite.buyer)
    key = f"e2e-{suite.run_id}-invalid-price"
    suite.fixtures["keys"].append(key)
    suite.save_journal()
    call("Checkout cannot assign price", "POST", "/api/v1/checkouts", 400, {"cartId": flow["cart"], "amount": 1},
         suite.buyer, {"Idempotency-Key": key})
    wrong, _ = call("Wrong password generic", "POST", "/api/v1/auth/login", 401,
                    {"email": suite.buyer["email"], "password": "incorrect-password"})
    absent, _ = call("Unknown account generic", "POST", "/api/v1/auth/login", 401,
                     {"email": f"missing-{suite.run_id}@example.test", "password": "incorrect-password"})
    observe("Login enumeration response parity", True, wrong == absent)
    call("Password length bounded before hashing", "POST", "/api/v1/auth/login", 400,
         {"email": suite.buyer["email"], "password": "x" * 129})
    _, headers = call("Sensitive /me", "GET", "/api/v1/auth/me", 200, actor=suite.buyer,
                      headers={"Origin": "https://untrusted.example"})
    observe("Sensitive cache disabled", True, "no-store" in headers.get("cache-control", ""))
    observe("No authentication cookie", False, "set-cookie" in headers)
    observe("No broad CORS", False, "access-control-allow-origin" in headers)
    observe("Content sniffing disabled", "nosniff", headers.get("x-content-type-options"))
    observe("Frame embedding denied", "DENY", headers.get("x-frame-options"))
    credentials, headers = call("Login cache policy", "POST", "/api/v1/auth/login", 200,
                                {"email": suite.buyer["email"], "password": suite.buyer["password"]})
    observe("Login is no-store", True, "no-store" in headers.get("cache-control", ""))
    _, headers = call("Refresh cache policy", "POST", "/api/v1/auth/refresh", 200, {"refreshToken": credentials["refreshToken"]})
    observe("Refresh is no-store", True, "no-store" in headers.get("cache-control", ""))
    _, headers = call("Client-secret cache policy", "POST", "/api/v1/checkouts", 200,
                      {"cartId": flow["cart"]}, suite.buyer, {"Idempotency-Key": flow["key"]})
    observe("Client secret is no-store", True, "no-store" in headers.get("cache-control", ""))
    _, headers = call("Unsafe correlation input", "GET", "/api/v1/products", 200,
                      headers={"X-Correlation-Id": "unsafe value"})
    observe("Unsafe correlation is replaced", True,
            str(uuid.UUID(headers["x-correlation-id"])) == headers["x-correlation-id"])
    for path in ["/internal/v1/orders/unknown", "/oauth2/token", "/api/v1/notifications", "/actuator/env", "/actuator/heapdump"]:
        call("Gateway excludes " + path, "GET", path, 403, actor=suite.buyer)
    for method in ["TRACE", "PATCH"]:
        call("Unsupported method " + method, method, "/api/v1/products", [400, 403, 404, 405], actor=suite.admin)
    call("Spoofed identity headers have no authority", "POST", "/api/v1/carts", 401, {},
         headers={"X-User-Id": suite.buyer["id"], "X-Roles": "ADMIN"})
    call("Forwarded headers do not grant authority", "POST", "/api/v1/carts", 401, {},
         headers={"X-Forwarded-Proto": "https", "X-Forwarded-Host": "attacker.example", "X-Forwarded-For": "127.0.0.1"})
    raw_call("Malformed JSON", b"{", 400)
    raw_call("Deep JSON bounded", b'{"x":' + b"[" * 2000 + b"0" + b"]" * 2000 + b"}", 400,
             path="/api/v1/carts", token=suite.buyer["accessToken"])
    for content_type in ["text/plain", "application/xml", None]:
        raw_call("Mutation content type " + str(content_type), b"{}", 415, content_type=content_type)
    oversized = b'{"password":"' + b"x" * (1024 * 1024) + b'"}'
    raw_call("Gateway body ceiling", oversized, 413)
    raw_call("Direct webhook body ceiling", oversized, 413, path="/api/v1/payments/stripe/webhook", direct=True)
    connection = http.client.HTTPConnection("127.0.0.1", 28087, timeout=45)
    try:
        connection.request("POST", "/api/v1/auth/login", body=iter([b"x" * 65536] * 17),
                           headers={"Content-Type": "application/json"}, encode_chunked=True)
        response = connection.getresponse()
        observe("Chunked body ceiling", 413, response.status)
        response.read()
    finally:
        connection.close()
    raw_call("Invalid webhook signature", b"{}", 400, path="/api/v1/payments/stripe/webhook", direct=True)
    call("SQL injection remains ordinary invalid UUID", "GET", "/api/v1/products?categoryId=%27%20OR%201%3D1--", 400)
    sku = f"E2E-{suite.run_id}-'OR1=1--"
    suite.fixtures["skus"].append(sku)
    suite.save_journal()
    literal_product, _ = call("SQL metacharacters are bound SKU values", "POST", "/api/v1/products", 201,
                             {"categoryId": product["categoryId"], "sku": sku, "name": "Literal SKU",
                              "slug": f"e2e-{suite.run_id}-sql", "description": None, "price": "12.3400", "currency": "RON"}, suite.admin)
    if literal_product and literal_product.get("id"):
        stored, _ = call("SQL literal round trip", "GET", "/api/v1/products/" + literal_product["id"], 200)
        observe("SQL literal preserved", True, stored["sku"] == sku)
    cart = suite.api("/api/v1/carts", "POST", {}, suite.buyer, 201)
    for index in range(100):
        suite.api(f"/api/v1/carts/{cart['id']}/items", "POST", {"productId": str(uuid.uuid4()), "quantity": 1}, suite.buyer)
    call("Cart aggregate bounded to 100 distinct lines", "POST", f"/api/v1/carts/{cart['id']}/items", 400,
         {"productId": str(uuid.uuid4()), "quantity": 1}, suite.buyer)
    bounded = suite.api(f"/api/v1/carts/{cart['id']}", actor=suite.buyer)
    observe("Rejected extra Cart line does not persist", 100, len(bounded["items"]))
    machine = suite.machine_token("checkout", "cart.internal")
    suite.private_values.append(machine)
    call("Machine is not customer", "GET", "/api/v1/carts/" + flow["cart"], 401, headers={"Authorization": "Bearer " + machine})
    status, _ = suite.network("api-gateway", "cart-service", f"/internal/v1/carts/{flow['cart']}/consumptions/{flow['id']}",
                                "PUT", {}, suite.buyer["accessToken"])
    observe("Customer is not machine", 401, status)
    for app in system.APPS:
        for path in ["env", "configprops", "heapdump", "threaddump", "beans", "mappings", "shutdown"]:
            status, _ = suite.network("api-gateway", app, "/actuator/" + path)
            observe("Sensitive Actuator hidden " + app + " " + path, [401, 403, 404], status)
    roles = ["identity", "catalog", "inventory", "cart", "checkout", "order", "payment", "notification"]
    for source in roles:
        observe("Owned database login " + source, source + "_user", suite.sql(source, "SELECT current_user;"))
        flags = suite.sql(source, "SELECT rolsuper OR rolcreatedb OR rolcreaterole FROM pg_roles WHERE rolname=current_user;")
        observe("Database least privilege " + source, "f", flags)
        for target in roles:
            if source == target:
                continue
            command = f'PGPASSWORD="${source.upper()}_DB_PASSWORD" psql -h 127.0.0.1 -U {source}_user -d commercecore_{target} -Atc "SELECT 1" >/dev/null 2>&1'
            denied = suite.compose("exec", "-T", "postgres", "sh", "-c", command, check=False)
            observe("Database isolation " + source + " -> " + target, True, denied.returncode != 0)
    for app in system.APPS:
        identifier = suite.compose("ps", "-q", app).stdout.strip()
        inspected = json.loads(suite.execute([suite.docker, "inspect", "--format",
            '{"user":{{json .Config.User}},"privileged":{{.HostConfig.Privileged}},"readonly":{{.HostConfig.ReadonlyRootfs}},"logs":{{json .HostConfig.LogConfig}},"caps":{{json .HostConfig.CapDrop}},"security":{{json .HostConfig.SecurityOpt}}}', identifier]).stdout)
        observe("Non-root application " + app, "10001:10001", inspected["user"])
        observe("Unprivileged application " + app, False, inspected["privileged"])
        observe("Dropped capabilities " + app, True, "ALL" in (inspected["caps"] or []))
        observe("No privilege escalation " + app, True, "no-new-privileges:true" in (inspected["security"] or []))
        observe("Read-only application root " + app, True, inspected["readonly"])
        observe("Bounded application logs " + app, True,
                inspected["logs"].get("Config", {}).get("max-size") == "10m"
                and inspected["logs"].get("Config", {}).get("max-file") == "3")
    suite.log_privacy()
    report = {"runId": suite.run_id, "label": label, "result": "PASSED" if all(item["result"] == "PASS" for item in findings) else "FINDINGS",
              "controls": findings}
    (suite.directory / "security.json").write_text(json.dumps(report, indent=2) + "\n")
    system.require(label == "baseline" or report["result"] == "PASSED", "Security regression controls failed; inspect safe matrix")
