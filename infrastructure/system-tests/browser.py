"""Optional isolated browser journey reusing the established system-test lifecycle.

No production endpoint or security shortcut is installed. The operator control
socket is loopback-only, privately authenticated and exists only for this process.
"""
import argparse
import hmac
import json
import os
import secrets
import shutil
import subprocess
import sys
import threading
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.dont_write_bytecode = True
from run import Suite, ROOT, OUTPUT, literal, require


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--headed', action='store_true', help='Visible browser for local provider verification')
    parser.add_argument('--repeat', type=int, choices=range(1, 4), default=1, help='Repeat each scenario with separate fixtures, never retry failures')
    parser.add_argument('--stripe', action='store_true', help='Explicit real sandbox browser journey; never live mode')
    args = parser.parse_args()
    args.cleanup = None
    args.pause_default_stack = True
    OUTPUT.mkdir(parents=True, exist_ok=True)
    lock = OUTPUT / 'running.lock'
    try:
        descriptor = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    except FileExistsError:
        print('FAIL another system/browser run holds the exclusive lock', flush=True)
        return 1
    with os.fdopen(descriptor, 'w', encoding='utf-8') as stream:
        stream.write(str(os.getpid()) + '\n')
    suite = Suite(args)
    control_secret = secrets.token_urlsafe(32)
    server = None
    child_journal = ROOT / '.local' / 'full-product-e2e' / ('fixtures-' + suite.run_id + '.json')
    code = 1
    try:
        suite.build_fixture()
        if args.stripe:
            key = suite.credentials.get('STRIPE_SECRET_KEY', '')
            require(key.startswith('sk_test_') and not key.startswith('sk_test_system_'), 'Real sandbox key required; live/absent keys rejected')
            os.environ['STRIPE_SECRET_KEY'] = key
            suite.prepare_stripe()
        suite.setup()
        suite.customer_setup()
        product = suite.product('browser', 3)

        class Control(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass  # Never emit credentials, request bodies or provider payloads.

            def do_POST(self):
                try:
                    require(self.path == ('/verify' if args.stripe else '/complete') and hmac.compare_digest(self.headers.get('Authorization', ''), 'Bearer ' + control_secret), 'Control request denied')
                    length = int(self.headers.get('Content-Length', '0'))
                    require(0 < length <= 8192, 'Control request too large')
                    payload = json.loads(self.rfile.read(length))
                    identifier = str(uuid.UUID(payload['checkoutId']))
                    actor = payload['actor']
                    suite.private_values.extend([actor['accessToken'], actor['email']])
                    identity = suite.api('/api/v1/auth/me', actor=actor)
                    require(identity['email'].startswith('e2e-' + suite.run_id + '-browser-'), 'Actor is not owned by this browser run')
                    checkout = suite.api('/api/v1/checkouts/' + identifier, actor=actor)
                    rows = suite.rows('checkout', 'SELECT idempotency_key FROM checkout.checkout_sessions WHERE id=' + literal(identifier))
                    key = rows[0]['idempotency_key']
                    require(key.startswith('e2e-' + suite.run_id + '-browser-'), 'Checkout is outside run namespace')
                    if key not in suite.fixtures['keys']:
                        suite.fixtures['keys'].append(key)
                        suite.save_journal()
                    attempts = suite.rows('payment', 'SELECT stripe_payment_intent_id FROM payment.payment_attempts WHERE id=' + literal(checkout['paymentAttemptId']))
                    flow = {'id': identifier, 'actor': actor, 'product': product, 'cart': checkout['cartId'],
                            'order': checkout['orderId'], 'payment': checkout['paymentAttemptId'],
                            'intent': attempts[0]['stripe_payment_intent_id'], 'event': 'evt_system_' + uuid.uuid4().hex}
                    require(flow['intent'].startswith('pi_system') != args.stripe, 'Provider mode does not match the owned intent')
                    if not args.stripe:
                        suite.webhook(flow)
                    else:
                        intent = suite.stripe_request('payment_intents/' + flow['intent'])
                        require(intent.get('livemode') is False and intent['status'] == 'succeeded', 'Sandbox payment is not succeeded')
                        require(intent['amount'] == 1234 and intent['currency'] == 'ron'
                                and intent['metadata'].get('paymentAttemptId') == flow['payment']
                                and intent['metadata'].get('orderId') == flow['order'],
                                'Sandbox payment identity or money differs from the checkout')
                        if isinstance(intent.get('client_secret'), str):
                            suite.private_values.append(intent['client_secret'])
                        (suite.directory / 'provider-resources.json').write_text(json.dumps({
                            'paymentIntentId': flow['intent'], 'livemode': False, 'status': 'succeeded',
                            'amount': intent['amount'], 'currency': intent['currency']}), encoding='utf-8')
                    suite.wait_sent(flow)
                    suite.assert_completed(flow)
                    require(len(suite.mail(flow)) == 1, 'Expected one owned Mailpit confirmation')
                    if not args.stripe:
                        suite.webhook(flow)
                    else:
                        events = suite.stripe_request('events?type=payment_intent.succeeded&limit=20')
                        matching = [event for event in events['data'] if event['data']['object']['id'] == flow['intent']]
                        require(len(matching) == 1, 'Exact sandbox success event not found')
                        suite.post_signed_event(matching[0])
                    suite.assert_completed(flow)
                    require(len(suite.mail(flow)) == 1, 'Duplicate webhook duplicated mail')
                    self.send_response(200)
                    self.send_header('Content-Type', 'application/json')
                    self.end_headers()
                    self.wfile.write(b'{"verified":true,"mailCount":1}')
                except Exception:
                    self.send_response(500)
                    self.end_headers()
                    self.wfile.write(b'Control verification failed; private details withheld')

        server = ThreadingHTTPServer(('127.0.0.1', 0), Control)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        environment = os.environ.copy()
        environment.update({'E2E_GATEWAY_URL': suite.gateway, 'E2E_ADMIN_EMAIL': suite.admin['email'],
                            'E2E_ADMIN_PASSWORD': suite.admin['password'], 'E2E_RUN_ID': suite.run_id,
                            'E2E_PRODUCT_ID': product['id'], 'VITE_STRIPE_PUBLISHABLE_KEY': 'pk_test_SYNTHETICBROWSERFIXTURE',
                            'E2E_CONTROL_URL': 'http://127.0.0.1:' + str(server.server_address[1]),
                            'E2E_CONTROL_TOKEN': control_secret, 'PLAYWRIGHT_NO_COPY_PROMPT': '1'})
        if args.headed:
            environment['E2E_STRIPE_HEADED'] = 'true'
        if args.stripe:
            public = {}
            for line in (ROOT / 'frontend/.env.local').read_text(encoding='utf-8-sig').splitlines():
                if '=' in line and not line.lstrip().startswith('#'):
                    name, value = line.split('=', 1)
                    public[name.strip()] = value.strip().strip(chr(34)).strip(chr(39))
            require(public.get('VITE_STRIPE_PUBLISHABLE_KEY', '').startswith('pk_test_'), 'Public sandbox key required; live key rejected')
            environment.update({'VITE_STRIPE_PUBLISHABLE_KEY': public['VITE_STRIPE_PUBLISHABLE_KEY'], 'E2E_STRIPE_ENABLED': 'true', 'E2E_BACKEND_CONTAINER': suite.project + '-payment-service-1', 'E2E_BROWSER_GREP': 'real Stripe browser sandbox purchase'})
        for name in ['STRIPE_SECRET_KEY', 'STRIPE_WEBHOOK_SECRET', 'STRIPE_API_KEY']:
            environment.pop(name, None)
        print('RUN isolated real-browser suite; provider ' + ('real Stripe SANDBOX' if args.stripe else 'explicitly simulated'), flush=True)
        node = shutil.which('node')
        require(bool(node), 'Node.js is required')
        command = [node, str(ROOT / 'frontend/node_modules/@playwright/test/cli.js'), 'test', '-c', 'playwright.real.config.ts']
        if args.repeat > 1:
            command.extend(['--repeat-each', str(args.repeat)])
        if environment.get('E2E_BROWSER_GREP'):
            command.extend(['--grep', environment['E2E_BROWSER_GREP']])
        result = subprocess.run(command, cwd=ROOT / 'frontend', env=environment,
                                capture_output=True, text=True, encoding='utf-8', timeout=600)
        for line in result.stdout.splitlines():
            if line.startswith(('PASS real-', 'FAIL real-', 'BLOCKED real-', 'NOT EXECUTED real-', 'FAIL browser runner', 'Browser result:')):
                print(line, flush=True)
        require(result.returncode == 0, 'Browser suite failed; only private/redacted diagnostics retained')
        with suite.scenario('browser-run monitoring and private logs'):
            suite.monitoring()
            suite.log_privacy()
        code = 0
    except Exception as failure:
        print('FAIL isolated browser gate:', type(failure).__name__, '(private details withheld)', flush=True)
    finally:
        if suite.listener:
            suite.listener.terminate()
            try:
                suite.listener.wait(timeout=10)
            except subprocess.TimeoutExpired:
                suite.listener.kill()
                suite.listener.wait(timeout=5)
        if server:
            server.shutdown()
            server.server_close()
        if child_journal.exists():
            journal = json.loads(child_journal.read_text(encoding='utf-8'))
            require(journal.get('runId') == suite.run_id, 'Browser journal run mismatch')
            for field in ['actors', 'skus', 'categorySlugs', 'keys']:
                suite.fixtures[field] = list(dict.fromkeys(suite.fixtures[field] + journal.get(field, [])))
            suite.save_journal()
        try:
            if args.stripe and suite.stack_started and suite.fixtures['keys']:
                require(all(key.startswith('e2e-' + suite.run_id + '-') for key in suite.fixtures['keys']), 'Provider journal key outside owned namespace')
                keys = ','.join(literal(key) for key in suite.fixtures['keys'])
                checkouts = suite.rows('checkout', 'SELECT id FROM checkout.checkout_sessions WHERE idempotency_key IN (' + keys + ')')
                if checkouts:
                    identifiers = ','.join(literal(row['id']) for row in checkouts)
                    records = suite.rows('payment', 'SELECT id, checkout_id, stripe_payment_intent_id, status FROM payment.payment_attempts WHERE checkout_id IN (' + identifiers + ')')
                    (suite.directory / 'provider-resource-ledger.json').write_text(json.dumps(records, indent=2), encoding='utf-8')
        except Exception:
            print('FAIL provider resource ledger; owned cleanup still runs', flush=True)
            code = 1
        try:
            suite.finish()
        except Exception as failure:
            print('FAIL owned cleanup/restore:', type(failure).__name__, '(use documented exact-run cleanup)', flush=True)
            code = 1
        lock.unlink(missing_ok=True)
        suite.outcome = 'PASSED' if code == 0 else 'FAILED'
        suite.report()
        print('Browser gate result:', suite.directory / 'result.json', flush=True)
    return code


if __name__ == '__main__':
    raise SystemExit(main())
