package cafe;

import static cafe.Application.*;

import java.time.*;
import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;

record Product(String id, String name, String category, int cents, boolean active) {}

@Profile("catalog")
@RestController
@RequestMapping("/api/v1/products")
class Menu {
  final JdbcTemplate db;

  Menu(JdbcTemplate db) {
    this.db = db;
  }

  @GetMapping
  Object list(@RequestParam(defaultValue = "") String q) {
    return db.queryForList(
        "select * from products where active and name ilike ? order by category desc,name",
        "%" + q + "%");
  }

  @GetMapping("/{id}")
  Object one(@PathVariable String id) {
    var rows = db.queryForList("select * from products where id=? and active", id);
    check(!rows.isEmpty(), 404, "Product unavailable");
    return rows.getFirst();
  }

  @PutMapping("/{id}")
  void save(@AuthenticationPrincipal Jwt j, @PathVariable String id, @RequestBody Product p) {
    check("ADMIN".equals(j.getClaimAsString("role")), 403, "Admin required");
    check(
        id.matches("[a-z0-9-]{1,40}")
            && p.name() != null
            && !p.name().isBlank()
            && p.category() != null
            && p.cents() > 0
            && p.cents() <= 100000,
        400,
        "Invalid product");
    db.update(
        "insert into products values(?,?,?,?,?) on conflict(id) do update set"
            + " name=excluded.name,category=excluded.category,cents=excluded.cents,active=excluded.active",
        id,
        p.name(),
        p.category(),
        p.cents(),
        p.active());
  }
}

@Profile("inventory")
@RestController
@RequestMapping("/api/v1/inventory")
class Stock {
  final JdbcTemplate db;

  Stock(JdbcTemplate db) {
    this.db = db;
  }

  @GetMapping
  Object list() {
    return db.queryForList("select * from stock order by id");
  }

  @PutMapping("/{id}")
  void set(
      @AuthenticationPrincipal Jwt j,
      @PathVariable String id,
      @RequestBody Map<String, Integer> input) {
    check(staff(j), 403, "Staff required");
    Integer n = input.get("available");
    check(n != null && n >= 0 && n <= 1000000, 400, "Invalid count");
    db.update(
        "insert into stock values(?,?) on conflict(id) do update set available=excluded.available",
        id,
        n);
  }
}

@Profile("payments")
@RestController
class Payments {
  final JdbcTemplate db;

  Payments(JdbcTemplate db) {
    this.db = db;
  }

  @GetMapping("/api/v1/payments/{ticket}")
  Object get(@AuthenticationPrincipal Jwt j, @PathVariable UUID ticket) {
    var rows =
        db.queryForList(
            "select ticket,owner,total,state from payments where ticket=? and (owner=? or ?)",
            ticket,
            uid(j),
            staff(j));
    check(!rows.isEmpty(), 404, "Payment unavailable");
    return rows.getFirst();
  }
}

@Profile("notifications")
@RestController
class Notifications {
  final JdbcTemplate db;

  Notifications(JdbcTemplate db) {
    this.db = db;
  }

  @GetMapping("/api/v1/notifications")
  Object get(@AuthenticationPrincipal Jwt j) {
    return db.queryForList(
        "select * from messages where owner=? order by created desc limit 100", uid(j));
  }
}
