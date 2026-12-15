package cafe;

import static cafe.Application.*;

import java.time.*;
import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

@Profile("orders")
@RestController
@RequestMapping("/api/v1/orders")
class Orders {
  final JdbcTemplate db;
  final Events events;
  final RestClient catalog;

  Orders(JdbcTemplate db, Events events, RestClient catalog) {
    this.db = db;
    this.events = events;
    this.catalog = catalog;
  }

  record Checkout(UUID reference, Map<String, Integer> items, String note, String method) {}

  @PostMapping
  @Transactional
  public Object place(@AuthenticationPrincipal Jwt j, @RequestBody Checkout c) {
    check(
        c.reference != null
            && c.items != null
            && !c.items.isEmpty()
            && c.items.size() <= 20
            && c.items.values().stream().allMatch(q -> q != null && q >= 1 && q <= 20),
        400,
        "Invalid cart");
    check("CARD".equals(c.method) || "PICKUP".equals(c.method), 400, "Choose a payment method");
    if ("CARD".equals(c.method))
      check(
          Boolean.parseBoolean(System.getenv("CARD_ENABLED")),
          503,
          "Card checkout is not configured");
    var note = Objects.toString(c.note, "");
    check(note.length() <= 160, 400, "Note too long");
    var items = new TreeMap<>(c.items);
    check(
        items.keySet().stream().allMatch(k -> k.matches("[a-z0-9-]{1,40}")),
        400,
        "Invalid product");
    var fingerprint = items.toString() + c.method + note;
    var owner = uid(j);
    var prior =
        db.queryForList("select * from tickets where owner=? and reference=?", owner, c.reference);
    if (!prior.isEmpty()) return replay(prior.getFirst(), fingerprint);
    Map<String, Product> products = new HashMap<>();
    for (var p : catalog.get().uri("/api/v1/products").retrieve().body(Product[].class))
      products.put(p.id(), p);
    check(products.keySet().containsAll(items.keySet()), 400, "Unavailable product");
    int total =
        items.entrySet().stream()
            .mapToInt(i -> products.get(i.getKey()).cents() * i.getValue())
            .sum();
    var id = UUID.randomUUID();
    if (db.update(
            "insert into"
                + " tickets(id,owner,reference,fingerprint,status,total,note,method,payment_state)"
                + " values(?,?,?,?,'PENDING',?,?,?,'PENDING') on conflict do nothing",
            id,
            owner,
            c.reference,
            fingerprint,
            total,
            note,
            c.method)
        == 0)
      return replay(
          db.queryForMap("select * from tickets where owner=? and reference=?", owner, c.reference),
          fingerprint);
    items.forEach(
        (k, q) ->
            db.update(
                "insert into items values(?,?,?,?,?)",
                id,
                k,
                products.get(k).name(),
                q,
                products.get(k).cents()));
    events.emit(new Event(UUID.randomUUID(), id, owner, "CREATED", items, total, c.method));
    return detail(j, id);
  }

  Object replay(Map<String, Object> row, String fingerprint) {
    check(fingerprint.equals(row.get("fingerprint")), 409, "Reference already used");
    return lines(row);
  }

  Map<String, Object> lines(Map<String, Object> row) {
    row.remove("fingerprint");
    row.put(
        "items",
        db.queryForList(
            "select product,name,qty,cents from items where ticket=? order by product",
            row.get("id")));
    return row;
  }

  @GetMapping("/{id}")
  Object detail(@AuthenticationPrincipal Jwt j, @PathVariable UUID id) {
    var rows =
        db.queryForList(
            "select * from tickets where id=? and (owner=? or ?)", id, uid(j), staff(j));
    check(!rows.isEmpty(), 404, "Order not found");
    return lines(rows.getFirst());
  }

  @GetMapping({"", "/my-orders"})
  Object list(@AuthenticationPrincipal Jwt j, @RequestParam(defaultValue = "false") boolean queue) {
    check(!queue || staff(j), 403, "Staff required");
    return db
        .queryForList(
            "select * from tickets where (not ? and owner=?) or (? and status in"
                + " ('PAID','UNPAID','PREPARING','READY')) order by created desc limit 50",
            queue,
            uid(j),
            queue)
        .stream()
        .map(this::lines)
        .toList();
  }

  @PatchMapping("/{id}/status")
  @Transactional
  public Object change(
      @AuthenticationPrincipal Jwt j,
      @PathVariable UUID id,
      @RequestBody Map<String, String> body) {
    String target = body.get("status");
    check(target != null, 400, "Missing status");
    var rows =
        db.queryForList(
            "select * from tickets where id=? and (owner=? or ?) for update", id, uid(j), staff(j));
    check(!rows.isEmpty(), 404, "Order not found");
    var row = rows.getFirst();
    var old = (String) row.get("status");
    boolean pickup = "PICKUP".equals(row.get("method"));
    boolean unpaid = "UNPAID".equals(row.get("payment_state"));
    if (target.equals("CANCELLED")) {
      check(
          (pickup && old.equals("UNPAID"))
              || ("LEGACY".equals(row.get("method")) && old.equals("PAID")),
          409,
          "Cannot cancel this ticket");
    } else {
      check(staff(j), 403, "Staff required");
      if (target.equals("PAYMENT_COLLECTED")) {
        check(pickup && unpaid && old.equals("READY"), 409, "Payment cannot be collected");
        db.update("update tickets set payment_state='PAID' where id=?", id);
      } else {
        check(
            target.equals(
                Map.of(
                        "UNPAID",
                        "PREPARING",
                        "PAID",
                        "PREPARING",
                        "PREPARING",
                        "READY",
                        "READY",
                        "COMPLETED")
                    .get(old)),
            409,
            "Invalid transition");
        check(!target.equals("COMPLETED") || !unpaid, 409, "Collect payment first");
      }
    }
    if (!target.equals("PAYMENT_COLLECTED"))
      db.update(
          "update tickets set status=?, payment_state=case when ?='CANCELLED' then 'CANCELLED' else"
              + " payment_state end where id=?",
          target,
          target,
          id);
    Map<String, Integer> items = new TreeMap<>();
    for (var i : db.queryForList("select * from items where ticket=?", id))
      items.put((String) i.get("product"), (Integer) i.get("qty"));
    events.emit(
        new Event(
            UUID.randomUUID(),
            id,
            (UUID) row.get("owner"),
            target,
            items,
            (Integer) row.get("total"),
            (String) row.get("method")));
    return detail(j, id);
  }
}
