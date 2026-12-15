# Pickup HTTP interface

All paths start with /api/v1. Use JSON and an Authorization header with a Bearer access token except for menu and stock reads and public session operations.

| Method and path | Body or result |
|---|---|
| POST /auth/register or /auth/login | email and password. Returns user, accessToken and refreshToken |
| POST /auth/refresh or /auth/logout | refreshToken. Refresh returns a replacement pair |
| GET /auth/me | Signed-in profile |
| GET /products?q=tea or /products/{id} | Active catalog |
| PUT /products/{id} | Admin upsert with name, category, cents and active. Set active false to retire |
| GET /inventory | Available counts |
| PUT /inventory/{id} | Staff sets available count |
| POST /orders | Checkout below. Returns a PENDING ticket |
| GET /orders or /orders/my-orders | Latest 50 customer orders |
| GET /orders?queue=true | Staff active queue |
| GET /orders/{id} | Owner or staff |
| PATCH /orders/{id}/status | status. Staff advances PAID to PREPARING to READY to COMPLETED. Owner or staff can move PAID to CANCELLED |
| GET /payments/{id} | Payment by order UUID for owner or staff |
| GET /notifications | Latest 100 customer messages |

```json
{
  "reference": "3902780a-6c82-45f3-85f2-f07e17139648",
  "items": {"latte": 2, "roll": 1},
  "note": "Pickup at the counter",
  "decline": false
}
```

Generate a new reference UUID for each intended purchase. Retry the identical payload with the same reference after a timeout. Reusing it with a different cart, note or payment simulation returns 409. Each cart supports up to 20 products with quantities from 1 to 20. Notes are limited to 160 characters. Payments may be absent while pending or sold out.
