package cafe;

import static cafe.Application.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.backoff.FixedBackOff;
import org.springframework.web.bind.annotation.*;

record Event(
    UUID id,
    UUID ticket,
    UUID owner,
    String status,
    Map<String, Integer> items,
    int total,
    String method) {
  Event next(String s) {
    return new Event(UUID.randomUUID(), ticket, owner, s, items, total, method);
  }
}

@Service
@Profile({"orders", "payments", "notifications", "inventory"})
class Events {
  final JdbcTemplate db;
  final KafkaTemplate<String, String> kafka;
  final ObjectMapper json;
  final String role;

  Events(
      JdbcTemplate db,
      KafkaTemplate<String, String> kafka,
      ObjectMapper json,
      @Value("${SERVICE}") String role,
      io.micrometer.core.instrument.MeterRegistry metrics) {
    this.db = db;
    this.kafka = kafka;
    this.json = json;
    this.role = role;
    metrics.gauge(
        "cafe.outbox.pending",
        db,
        d -> d.queryForObject("select count(*) from outbox where published is null", Long.class));
  }

  @Bean
  org.apache.kafka.clients.admin.NewTopic topic() {
    return TopicBuilder.name("cafe.events").partitions(3).replicas(1).build();
  }

  @Bean
  DefaultErrorHandler retry() {
    return new DefaultErrorHandler(new FixedBackOff(2000, FixedBackOff.UNLIMITED_ATTEMPTS));
  }

  void emit(Event event) {
    try {
      db.update(
          "insert into outbox(event_id,order_id,body) values(?,?,?)",
          event.id(),
          event.ticket(),
          json.writeValueAsString(event));
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  // A crash between broker acknowledgement and commit may produce a duplicate.
  @Scheduled(fixedDelay = 300)
  @Transactional
  public void publish() throws Exception {
    if (role.equals("notifications")) return;
    for (var row :
        db.queryForList(
            "select * from outbox where published is null order by seq limit 20 for update")) {
      kafka
          .send("cafe.events", row.get("order_id").toString(), (String) row.get("body"))
          .get(10, java.util.concurrent.TimeUnit.SECONDS);
      db.update("update outbox set published=now() where seq=?", row.get("seq"));
    }
  }

  @KafkaListener(topics = "cafe.events", groupId = "${SERVICE}")
  @Transactional(rollbackFor = Exception.class)
  public void consume(String body) throws Exception {
    var e = json.readValue(body, Event.class);
    if (db.update("insert into inbox(event_id) values(?) on conflict do nothing", e.id()) == 0)
      return;
    switch (role) {
      case "inventory" -> reserve(e);
      case "payments" -> {
        if (e.status().equals("RESERVED")) {
          String state =
              "PICKUP".equals(e.method())
                  ? "UNPAID"
                  : "CARD".equals(e.method()) ? "PENDING_PAYMENT" : "DECLINED";
          if (db.update(
                  "insert into payments(ticket,owner,total,state,reservation) values(?,?,?,?,?) on"
                      + " conflict do nothing",
                  e.ticket(),
                  e.owner(),
                  e.total(),
                  state,
                  body)
              > 0) emit(e.next(state));
        }
        if (e.status().equals("PAYMENT_COLLECTED"))
          db.update(
              "update payments set state='PAID' where ticket=? and state='UNPAID'", e.ticket());
        if (e.status().equals("CANCELLED"))
          db.update(
              "update payments set state='CANCELLED' where ticket=? and state in ('UNPAID','PAID')",
              e.ticket());
      }
      case "orders" -> {
        if (Set.of("UNPAID", "PENDING_PAYMENT", "DECLINED", "SOLD_OUT").contains(e.status()))
          db.update(
              "update tickets set status=?,payment_state=? where id=? and status='PENDING'",
              e.status(),
              e.status(),
              e.ticket());
        if (Set.of("PAID", "EXPIRED").contains(e.status()))
          db.update(
              "update tickets set status=?,payment_state=? where id=? and status='PENDING_PAYMENT'"
                  + " and method='CARD'",
              e.status(),
              e.status(),
              e.ticket());
      }
      case "notifications" ->
          db.update(
              "insert into messages(id,owner,ticket,status) values(?,?,?,?)",
              e.id(),
              e.owner(),
              e.ticket(),
              e.status());
    }
  }

  void reserve(Event e) {
    var items = new TreeMap<>(e.items());
    if (e.status().equals("CREATED")) {
      // Consistent lock ordering avoids deadlocks between multi-item orders.
      for (var line : items.entrySet()) {
        var stock =
            db.queryForList(
                "select available from stock where id=? for update", Integer.class, line.getKey());
        if (stock.isEmpty() || stock.getFirst() < line.getValue()) {
          emit(e.next("SOLD_OUT"));
          return;
        }
      }
      db.update("insert into reservations values(?,'HELD')", e.ticket());
      items.forEach(
          (id, n) -> db.update("update stock set available=available-? where id=?", n, id));
      emit(e.next("RESERVED"));
    }
    if (Set.of("DECLINED", "CANCELLED", "EXPIRED").contains(e.status())
        && db.update(
                "update reservations set state='RELEASED' where ticket=? and state='HELD'",
                e.ticket())
            == 1)
      items.forEach(
          (id, n) -> db.update("update stock set available=available+? where id=?", n, id));
    if (e.status().equals("COMPLETED"))
      db.update("update reservations set state='USED' where ticket=?", e.ticket());
  }
}
