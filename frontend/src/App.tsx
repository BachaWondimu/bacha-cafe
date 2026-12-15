import { useState, useEffect, useRef } from "react";
import { api, logout, setSession, type Session } from "./api";
type Product = { id: string; name: string; category: string; cents: number };
type Order = {
  id: string;
  status: string;
  total: number;
  method: string;
  payment_state: string;
  note: string;
  items: { name: string; qty: number }[];
};
type Stock = { id: string; available: number };
type Message = { ticket: string; status: string };
const money = (n: number) => "$" + (n / 100).toFixed(2);
const next: Record<string, string> = {
  UNPAID: "PREPARING",
  PAID: "PREPARING",
  PREPARING: "READY",
  READY: "COMPLETED",
};
const pictures = ["latte", "tea", "roll", "cold", "filter", "butter"];
export default function App() {
  const [user, setUser] = useState<Session["user"]>();
  const [menu, setMenu] = useState<Product[]>([]);
  const [stock, setStock] = useState<Record<string, number>>({});
  const [orders, setOrders] = useState<Order[]>([]);
  const [messages, setMessages] = useState<Message[]>([]);
  const [cart, setCart] = useState<Record<string, number>>({});
  const [note, setNote] = useState("");
  const [method, setMethod] = useState("");
  const [card, setCard] = useState(false);
  const [links, setLinks] = useState<Record<string, string>>({});
  useEffect(() => {
    setMethod("");
    setLinks({});
    setCard(false);
    if (user)
      api<{ card: boolean }>("payments/options")
        .then((x) => setCard(x.card))
        .catch(() => setCard(false));
  }, [user]);
  async function prepareCard(id: string) {
    const { url } = await api<{ url: string }>(
      "payments/" + id + "/checkout",
      {},
    );
    setLinks((prev) => ({ ...prev, [id]: url }));
  }
  const [create, setCreate] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [tick, refresh] = useState(0);
  const reference = useRef("");
  const staff = user && user.role !== "CUSTOMER";
  const lines = menu.filter((p) => cart[p.id]);
  const total = lines.reduce((n, p) => n + p.cents * cart[p.id], 0);
  useEffect(() => {
    let active = true;
    async function update() {
      try {
        const [m, s, o, n] = await Promise.all([
          api<Product[]>("products"),
          api<Stock[]>("inventory"),
          user ? api<Order[]>("orders" + (staff ? "?queue=true" : "")) : [],
          user && !staff ? api<Message[]>("notifications") : [],
        ]);
        if (active) {
          setMenu(m);
          setStock(Object.fromEntries(s.map((x) => [x.id, x.available])));
          setOrders(o);
          setMessages(n);
        }
      } catch (e) {
        if (active) setError((e as Error).message);
      }
    }
    update();
    const t = setInterval(update, user ? 3500 : 12000);
    return () => {
      active = false;
      clearInterval(t);
    };
  }, [user, tick]);
  async function run(fn: () => Promise<void>) {
    setBusy(true);
    setError("");
    try {
      await fn();
      refresh((x) => x + 1);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  function change(id: string, n: number) {
    reference.current = "";
    setCart({ ...cart, [id]: n });
  }
  function status(id: string, status: string) {
    run(() => api("orders/" + id + "/status", { status }, "PATCH"));
  }
  async function checkout() {
    if (!reference.current) reference.current = crypto.randomUUID();
    const order = await api<Order>("orders", {
      reference: reference.current,
      items: Object.fromEntries(lines.map((p) => [p.id, cart[p.id]])),
      note,
      method,
    });
    setCart({});
    setNote("");
    setMethod("");
    reference.current = "";
    document.getElementById("tickets")?.scrollIntoView();
    if (method === "CARD") {
      for (let i = 0; i < 20; i++) {
        await new Promise((resolve) => setTimeout(resolve, 500));
        const ticket = await api<Order>("orders/" + order.id);
        if (ticket.status === "PENDING_PAYMENT") {
          await prepareCard(order.id);
          break;
        }
        if (ticket.status !== "PENDING") break;
      }
    }
  }
  return (
    <main>
      <header>
        <strong>Bacha Café</strong>
        <span>Pickup only</span>
        {user ? (
          <button
            disabled={busy}
            onClick={() =>
              run(async () => {
                setUser(undefined);
                setOrders([]);
                setMessages([]);
                reference.current = "";
                await logout();
              })
            }
          >
            Sign out
          </button>
        ) : (
          <a href="#bag">
            Your bag · {Object.values(cart).reduce((a, b) => a + b, 0)}
          </a>
        )}
      </header>
      <section className="hero">
        <small>
          {staff ? "STAFF • LIVE QUEUE" : "COFFEE & BAKERY • PICKUP DEMO"}
        </small>
        <h1>{staff ? "At the counter" : "A little coffee break."}</h1>
        <p>
          {staff
            ? "Move each ticket through preparation, pickup and completion."
            : "Choose your favorites and follow your order from the bar to the counter."}
        </p>
      </section>
      {error && (
        <p role="alert">
          {error} <button onClick={() => setError("")}>Dismiss</button>
        </p>
      )}
      <div className="layout">
        <section>
          {!staff && (
            <div className="grid">
              {menu.map((p) => (
                <article key={p.id}>
                  <img
                    alt=""
                    src={
                      "/menu/" +
                      (pictures.includes(p.id) ? p.id : "filter") +
                      ".svg"
                    }
                  />
                  <small>
                    {p.category} · {stock[p.id] || 0} left
                  </small>
                  <h3>{p.name}</h3>
                  <div className="row">
                    {money(p.cents)}
                    <button
                      disabled={
                        busy ||
                        !(stock[p.id] > (cart[p.id] || 0)) ||
                        (cart[p.id] || 0) >= 20
                      }
                      onClick={() => change(p.id, (cart[p.id] || 0) + 1)}
                    >
                      + Add
                    </button>
                  </div>
                </article>
              ))}
            </div>
          )}
          <div id="tickets">
            {user && (
              <>
                <h2>{staff ? "Pickup queue" : "Your orders"}</h2>
                {!orders.length && <p>No orders yet.</p>}
                {orders.map((o) => (
                  <article key={o.id}>
                    <div className="row">
                      <b>
                        #{o.id.slice(0, 8)} · {money(o.total)}
                      </b>
                      <small>
                        {o.method === "LEGACY" && o.status === "PAID"
                          ? "SIMULATED"
                          : o.status.replaceAll("_", " ")}
                      </small>
                    </div>
                    <p>
                      {o.items.map((i) => i.qty + " × " + i.name).join(", ")}
                    </p>
                    <p>{o.note}</p>
                    {o.method === "PICKUP" && o.payment_state === "UNPAID" && (
                      <p>Due at pickup · {money(o.total)}</p>
                    )}
                    {o.method === "PICKUP" && o.payment_state === "PAID" && (
                      <p>Payment collected at pickup</p>
                    )}
                    {o.status === "PENDING_PAYMENT" && !staff && (
                      <>
                        <p>
                          Use Stripe test mode. Return to this tab after
                          checkout. If your card is declined, retry in Stripe.
                        </p>
                        {links[o.id] ? (
                          <a
                            className="pay"
                            target="_blank"
                            rel="noopener noreferrer"
                            href={links[o.id]}
                          >
                            Enter card details · {money(o.total)} ↗
                          </a>
                        ) : (
                          <button
                            disabled={busy}
                            onClick={() => run(() => prepareCard(o.id))}
                          >
                            Resume card checkout
                          </button>
                        )}
                      </>
                    )}
                    {staff &&
                    o.status === "READY" &&
                    o.payment_state === "UNPAID" ? (
                      <button
                        disabled={busy}
                        onClick={() => {
                          if (
                            window.confirm(
                              "Have you collected " +
                                money(o.total) +
                                " at the counter?",
                            )
                          )
                            status(o.id, "PAYMENT_COLLECTED");
                        }}
                      >
                        Confirm payment collected
                      </button>
                    ) : (
                      staff &&
                      next[o.status] && (
                        <button
                          disabled={busy}
                          onClick={() => status(o.id, next[o.status])}
                        >
                          Mark {next[o.status].toLowerCase()}
                        </button>
                      )
                    )}
                    {(o.status === "UNPAID" ||
                      (o.method === "LEGACY" && o.status === "PAID")) && (
                      <button
                        className="light"
                        disabled={busy}
                        onClick={() => status(o.id, "CANCELLED")}
                      >
                        Cancel order
                      </button>
                    )}
                  </article>
                ))}
              </>
            )}
          </div>
        </section>
        <aside id="bag">
          {staff ? (
            <>
              <h2>Stock on hand</h2>
              {menu.map((p) => (
                <form
                  key={p.id + stock[p.id]}
                  onSubmit={(e) => {
                    e.preventDefault();
                    const available = Number(
                      new FormData(e.currentTarget).get("qty"),
                    );
                    run(() => api("inventory/" + p.id, { available }, "PUT"));
                  }}
                >
                  <label>
                    {p.name}
                    <input
                      name="qty"
                      type="number"
                      min="0"
                      required
                      defaultValue={stock[p.id] || 0}
                    />
                  </label>
                  <button disabled={busy}>Update</button>
                </form>
              ))}
            </>
          ) : (
            <>
              <h2>Your bag</h2>
              {!lines.length && <p>Add a drink or a pastry to start.</p>}
              {lines.map((p) => (
                <div key={p.id}>
                  <p>
                    {p.name} · {money(cart[p.id] * p.cents)}
                  </p>
                  <button
                    disabled={busy}
                    aria-label={"Remove " + p.name}
                    onClick={() => change(p.id, cart[p.id] - 1)}
                  >
                    −
                  </button>{" "}
                  {cart[p.id]}{" "}
                  <button
                    disabled={busy || cart[p.id] >= Math.min(stock[p.id], 20)}
                    aria-label={"Add " + p.name}
                    onClick={() => change(p.id, cart[p.id] + 1)}
                  >
                    +
                  </button>
                </div>
              ))}
              <h3>Total · {money(total)}</h3>
              {!user ? (
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    const input = Object.fromEntries(
                      new FormData(e.currentTarget),
                    );
                    run(async () => {
                      const s = await api<Session>(
                        "auth/" + (create ? "register" : "login"),
                        input,
                      );
                      setSession(s);
                      setUser(s.user);
                    });
                  }}
                >
                  <label>
                    Email
                    <input required type="email" name="email" />
                  </label>
                  <label>
                    Password · 10+ characters
                    <input
                      required
                      type="password"
                      name="password"
                      minLength={10}
                    />
                  </label>
                  <button disabled={busy}>
                    {create ? "Create account" : "Sign in"}
                  </button>
                  <button
                    type="button"
                    className="light"
                    onClick={() => setCreate(!create)}
                  >
                    {create ? "Back to sign in" : "Register"}
                  </button>
                </form>
              ) : (
                <>
                  <label>
                    Pickup note
                    <input
                      value={note}
                      disabled={busy}
                      maxLength={160}
                      onChange={(e) => {
                        reference.current = "";
                        setNote(e.target.value);
                      }}
                    />
                  </label>
                  <fieldset disabled={busy}>
                    <legend>Payment method</legend>
                    {["CARD", "PICKUP"].map((value) => (
                      <label key={value} className="choice">
                        <input
                          type="radio"
                          name="payment"
                          checked={method === value}
                          disabled={value === "CARD" && !card}
                          onChange={() => {
                            reference.current = "";
                            setMethod(value);
                          }}
                        />
                        <span>
                          <b>
                            {value === "CARD"
                              ? "Credit or debit card"
                              : "Pay at pickup"}
                          </b>
                          <small>
                            {value === "CARD"
                              ? card
                                ? "Stripe test checkout · eligible wallets available"
                                : "Stripe test checkout needs setup"
                              : "Pay when you collect your order"}
                          </small>
                        </span>
                      </label>
                    ))}
                  </fieldset>
                  <p>Demo only. No real charges.</p>
                  <button
                    onClick={() => run(checkout)}
                    disabled={
                      busy ||
                      !lines.length ||
                      !method ||
                      (method === "CARD" && !card)
                    }
                  >
                    {method === "CARD"
                      ? "Continue to card checkout"
                      : "Place pickup order"}
                  </button>
                  <h3>Updates</h3>
                  {messages.slice(0, 5).map((m, i) => (
                    <p key={i}>
                      #{m.ticket.slice(0, 8)} · {m.status}
                    </p>
                  ))}
                </>
              )}
            </>
          )}
        </aside>
      </div>
    </main>
  );
}
