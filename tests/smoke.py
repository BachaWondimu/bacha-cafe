"""Run only against a disposable demo. One successful order consumes stock."""
import json, os, time, uuid
from urllib.request import Request, urlopen
from urllib.error import HTTPError

ports = dict(auth=8081, products=8082, orders=8083, inventory=8084, payments=8085, notifications=8086)

def call(path, token='', data=None, method=None, error=None):
    port = ports[path.split('?')[0].split('/')[0]] if os.getenv('DIRECT') else 8080
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    request = Request(f'http://localhost:{port}/api/v1/{path}',
                      None if data is None else json.dumps(data).encode(), headers, method=method)
    try:
        with urlopen(request, timeout=10) as response:
            assert error is None, (path, error)
            return json.loads(response.read() or 'null')
    except HTTPError as ex:
        if ex.code != error:
            raise AssertionError((path, ex.code, ex.read())) from ex

def eventually(fn):
    for _ in range(100):
        if fn():
            return
        time.sleep(.4)
    raise AssertionError('Timed out waiting for ' + str(fn))

def signup():
    return call('auth/register', data=dict(email=f'{uuid.uuid4()}@example.org', password=str(uuid.uuid4())))

call('orders', error=401)
refresh = dict(refreshToken=signup()['refreshToken'])
session = call('auth/refresh', data=refresh)
call('auth/refresh', data=refresh, error=401)
user = session['accessToken']
other = signup()['accessToken']
staff = call('auth/login', data=dict(email='staff@cafe.local', password=os.environ['STAFF_PASSWORD']))['accessToken']
call('orders?queue=true', user, error=403)
call('orders?queue=true', staff)
def stock():
    return next(x['available'] for x in call('inventory') if x['id']=='butter')
initial = stock()
assert 0 < initial < 20

def place(expected, qty=1, method="PICKUP"):
    cart = dict(reference=str(uuid.uuid4()), items=dict(butter=qty), method=method, total=1)
    order = call('orders', user, cart)
    assert order['total'] == 350 * qty
    ticket = order['id']
    assert call('orders', user, cart)['id'] == ticket
    call('orders', user, dict(cart, note='different'), error=409)
    path = 'orders/' + ticket
    call(path, other, error=404)
    eventually(lambda: call(path, user)['status'] == expected)
    print(expected, ticket, flush=True)
    return ticket

place('SOLD_OUT', initial+1)
call('orders', user, dict(reference=str(uuid.uuid4()), items=dict(butter=1)), error=400)
ticket = place('UNPAID')
call('orders/'+ticket+'/status', user, dict(status='CANCELLED'), 'PATCH')
eventually(lambda: stock() == initial and call('payments/'+ticket,user)['state']=='CANCELLED')
ticket = place('UNPAID')
path = 'orders/'+ticket+'/status'
call(path, user, dict(status='PREPARING'), 'PATCH', 403)
call(path, staff, dict(status='READY'), 'PATCH', 409)
for state in ['PREPARING','READY']:
    assert call(path, staff, dict(status=state), 'PATCH')['status']==state
call(path, staff, dict(status='COMPLETED'), 'PATCH', 409)
call(path, user, dict(status='PAYMENT_COLLECTED'), 'PATCH', 403)
assert call(path, staff, dict(status='PAYMENT_COLLECTED'), 'PATCH')['payment_state']=='PAID'
call(path, staff, dict(status='PAYMENT_COLLECTED'), 'PATCH', 409)
eventually(lambda: call('payments/'+ticket,user)['state']=='PAID')
assert call(path, staff, dict(status='COMPLETED'), 'PATCH')['status']=='COMPLETED'
eventually(lambda: any(m['ticket']==ticket and m['status']=='COMPLETED' for m in call('notifications',user)))
assert stock() == initial-1
call('auth/logout', data=dict(refreshToken=session['refreshToken']))
call('auth/refresh', data=dict(refreshToken=session['refreshToken']), error=401)
print('Pickup smoke test passed')
