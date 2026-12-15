"""Local integration fixture only. Requires the sandbox build in tests/stripe.sh."""
import hashlib
import hmac
import threading
from http.server import HTTPServer, BaseHTTPRequestHandler
from urllib.parse import parse_qs
from smoke import (call, place, eventually, user, staff, other,
                   stock, json, os, Request, HTTPError, urlopen, time)


class Stripe(BaseHTTPRequestHandler):
    def do_POST(self):
        assert self.path == '/v1/checkout/sessions'
        form = parse_qs(self.rfile.read(int(self.headers['Content-Length'])).decode())
        ref = form['client_reference_id'][0]
        assert self.headers['Idempotency-Key'] == 'cafe-' + ref
        assert form['line_items[0][price_data][unit_amount]'] == ['350']
        assert form['mode'] == ['payment']
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(json.dumps(dict(id='cs_test_'+ref, livemode=False,
            url='https://checkout.stripe.com/test/'+ref)).encode())


def send(ticket, result='completed', amount=350, forged=False, expected=200):
    session = dict(id='cs_test_'+ticket, livemode=False, client_reference_id=ticket,
                   mode='payment', payment_status='paid' if result=='completed' else 'unpaid',
                   status='expired' if result=='expired' else 'complete', currency='usd', amount_total=amount)
    body = json.dumps(dict(type='checkout.session.'+result, livemode=False, data=dict(object=session))).encode()
    t = str(int(time.time()))
    key = 'invalid' if forged else os.environ['STRIPE_WEBHOOK_SECRET']
    digest = hmac.new(key.encode(), t.encode()+b'.'+body, hashlib.sha256).hexdigest()
    req = Request('http://localhost:8085/api/v1/payments/webhook', body,
                  {'Content-Type':'application/json','Stripe-Signature':f't={t},v1={digest}'})
    try:
        with urlopen(req, timeout=5) as r:
            assert r.status == expected
    except HTTPError as e:
        assert e.code == expected, e.code


server = HTTPServer(('127.0.0.1', 9191), Stripe)
threading.Thread(target=server.serve_forever, daemon=True).start()
# The smoke test revoked its refresh token. Its short-lived access token is still valid.
initial = stock()
for result in ['expired', 'completed']:
    ticket = place('PENDING_PAYMENT', method='CARD')
    path = 'payments/'+ticket+'/checkout'
    call(path, other, {}, error=404)
    first = call(path, user, {})
    assert first == call(path, user, {})
    send(ticket, forged=True, expected=400)
    send(ticket, amount=1, expected=400)
    call('orders/'+ticket+'/status', staff, dict(status='PAYMENT_COLLECTED'), 'PATCH', 409)
    assert call('payments/'+ticket, user)['state']=='PENDING_PAYMENT'
    send(ticket, result)
    send(ticket, result)
    state = 'EXPIRED' if result=='expired' else 'PAID'
    eventually(lambda: call('orders/'+ticket, user)['status']==state)
    if result=='expired':
        eventually(lambda: stock()==initial)
    call(path, user, {}, error=409)
server.shutdown()
print('Stripe fixture passed')
