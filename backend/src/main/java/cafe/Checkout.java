package cafe;

import static cafe.Application.*;

import com.fasterxml.jackson.databind.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

@Profile("payments")
@RestController
@RequestMapping("/api/v1/payments")
class Checkout {
  final JdbcTemplate db;
  final Events events;
  final ObjectMapper json;
  final String key, secret, origin;
  final RestClient stripe;

  Checkout(
      JdbcTemplate db,
      Events events,
      ObjectMapper json,
      @Value("${STRIPE_SECRET_KEY:}") String key,
      @Value("${STRIPE_WEBHOOK_SECRET:}") String secret,
      @Value("${CAFE_URL:http://localhost:8080}") String origin) {
    this.db = db;
    this.events = events;
    this.json = json;
    this.key = key;
    this.secret = secret;
    this.origin = origin;
    var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(4000);
    factory.setReadTimeout(8000);
    stripe = RestClient.builder().baseUrl("https://api.stripe.com").requestFactory(factory).build();
  }

  @GetMapping("/options")
  Map<String, Boolean> options() {
    return Map.of("card", key.startsWith("sk_test_") && secret.startsWith("whsec_"));
  }

  @PostMapping("/{ticket}/checkout")
  @Transactional
  public Map<String, String> start(@AuthenticationPrincipal Jwt user, @PathVariable UUID ticket) {
    check(options().get("card"), 503, "Stripe test checkout is unavailable");
    var rows =
        db.queryForList(
            "select * from payments where ticket=? and owner=? for update", ticket, uid(user));
    check(!rows.isEmpty(), 404, "Payment not found");
    var row = rows.getFirst();
    check("PENDING_PAYMENT".equals(row.get("state")), 409, "Payment is closed");
    if (row.get("checkout_url") != null) return Map.of("url", (String) row.get("checkout_url"));
    long expiration = ((java.sql.Timestamp) row.get("created")).toInstant().getEpochSecond() + 3600;
    check(expiration > Instant.now().getEpochSecond() + 1805, 409, "Checkout window closed");
    var form = new LinkedMultiValueMap<String, String>();
    form.add("mode", "payment");
    form.add("payment_method_types[0]", "card");
    form.add("billing_address_collection", "required");
    form.add("client_reference_id", ticket.toString());
    form.add("expires_at", Long.toString(expiration));
    form.add("line_items[0][price_data][currency]", "usd");
    form.add("line_items[0][price_data][unit_amount]", row.get("total").toString());
    form.add(
        "line_items[0][price_data][product_data][name]",
        "Bacha Café pickup #" + ticket.toString().substring(0, 8));
    form.add("line_items[0][quantity]", "1");
    form.add("success_url", origin + "/return.html?result=submitted");
    form.add("cancel_url", origin + "/return.html?result=cancelled");
    JsonNode session;
    try {
      session =
          stripe
              .post()
              .uri("/v1/checkout/sessions")
              .headers(h -> h.setBearerAuth(key))
              .header("Idempotency-Key", "cafe-" + ticket)
              .contentType(MediaType.APPLICATION_FORM_URLENCODED)
              .body(form)
              .retrieve()
              .body(JsonNode.class);
    } catch (org.springframework.web.client.RestClientException ex) {
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.BAD_GATEWAY, "Stripe unavailable. Retry this order.");
    }
    check(
        session != null
            && !session.path("livemode").asBoolean(true)
            && session.path("id").asText().startsWith("cs_test_")
            && session.path("url").asText().startsWith("https://checkout.stripe.com/"),
        502,
        "Invalid test session");
    String url = session.path("url").asText();
    db.update(
        "update payments set session_id=?,checkout_url=? where ticket=?",
        session.path("id").asText(),
        url,
        ticket);
    return Map.of("url", url);
  }

  boolean valid(String header, byte[] body) throws Exception {
    if (!secret.startsWith("whsec_")) return false;
    var parts = Arrays.asList(header.split(","));
    String t =
        parts.stream()
            .filter(p -> p.startsWith("t="))
            .map(p -> p.substring(2))
            .findFirst()
            .orElse("");
    if (!t.matches("[0-9]{10}")
        || Math.abs(Instant.now().getEpochSecond() - Long.parseLong(t)) > 300) return false;
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    mac.update((t + ".").getBytes(StandardCharsets.UTF_8));
    byte[] expected = mac.doFinal(body);
    return parts.stream()
        .filter(p -> p.matches("v1=[0-9a-f]{64}"))
        .anyMatch(p -> MessageDigest.isEqual(expected, HexFormat.of().parseHex(p.substring(3))));
  }

  @PostMapping("/webhook")
  @Transactional(rollbackFor = Exception.class)
  public void webhook(@RequestHeader("Stripe-Signature") String signature, @RequestBody byte[] body)
      throws Exception {
    check(valid(signature, body), 400, "Invalid signature");
    var event = json.readTree(body);
    String type = event.path("type").asText();
    if (!Set.of("checkout.session.completed", "checkout.session.expired").contains(type)) return;
    var session = event.path("data").path("object");
    check(
        !event.path("livemode").asBoolean(true)
            && !session.path("livemode").asBoolean(true)
            && session.path("mode").asText().equals("payment"),
        400,
        "Test payments only");
    var rows =
        db.queryForList(
            "select * from payments where session_id=? for update", session.path("id").asText());
    if (rows.isEmpty()) return;
    var row = rows.getFirst();
    if (!"PENDING_PAYMENT".equals(row.get("state"))) return;
    var e = json.readValue((String) row.get("reservation"), Event.class);
    check(
        e.ticket().toString().equals(session.path("client_reference_id").asText())
            && session.path("amount_total").asLong(-1) == e.total()
            && "usd".equals(session.path("currency").asText()),
        400,
        "Mismatched checkout");
    boolean paid = type.equals("checkout.session.completed");
    if (paid)
      check("paid".equals(session.path("payment_status").asText()), 400, "Payment unconfirmed");
    else check("expired".equals(session.path("status").asText()), 400, "Session still active");
    finish(e, paid ? "PAID" : "EXPIRED");
  }

  void finish(Event e, String state) {
    db.update("update payments set state=?,checkout_url=null where ticket=?", state, e.ticket());
    events.emit(e.next(state));
  }

  @Scheduled(fixedDelay = 60000)
  @Transactional(rollbackFor = Exception.class)
  public void abandoned() throws Exception {
    for (var row :
        db.queryForList(
            "select reservation from payments where state='PENDING_PAYMENT' and session_id is null"
                + " and created<now()-interval '30 minutes' for update skip locked"))
      finish(json.readValue((String) row.get("reservation"), Event.class), "EXPIRED");
  }
}
