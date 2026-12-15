export type Session = {
  accessToken: string;
  refreshToken: string;
  user: { email: string; role: string };
};
let session: Session | undefined;
let rotating: Promise<void> | undefined;
export function setSession(s?: Session) {
  session = s;
}
export async function api<T>(
  path: string,
  data?: unknown,
  method = data ? "POST" : "GET",
  retry = true,
): Promise<T> {
  const before = session;
  const res = await fetch("/api/v1/" + path, {
    method,
    headers: {
      "Content-Type": "application/json",
      ...(before ? { Authorization: "Bearer " + before.accessToken } : {}),
    },
    body: JSON.stringify(data),
  });
  if (res.status === 401 && before && retry && !path.startsWith("auth/")) {
    if (session === before) {
      rotating ??= api<Session>("auth/refresh", {
        refreshToken: before.refreshToken,
      })
        .then((s) => {
          if (session === before) session = s;
        })
        .finally(() => {
          rotating = undefined;
        });
      await rotating;
    }
    if (session) return api(path, data, method, false);
  }
  const text = await res.text();
  if (!res.ok) {
    let reason = "Please try again (" + res.status + ")";
    try {
      reason = JSON.parse(text).detail || reason;
    } catch {}
    throw Error(
      res.status === 401 ? "Check your credentials or sign in again." : reason,
    );
  }
  return (text ? JSON.parse(text) : undefined) as T;
}
export async function logout() {
  const refreshToken = session?.refreshToken;
  session = undefined;
  if (refreshToken) await api("auth/logout", { refreshToken });
}
