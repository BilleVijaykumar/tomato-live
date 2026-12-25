export const AUTH_COOKIE_NAME = "tomato_token";
export const BFF_PROXY_HEADER = "x-tomato-bff-proxy";
export const UPSTREAM_TIMEOUT_MS = 10_000;

export function getBackendBaseUrl(): string {
  const url =
    process.env.API_BASE_URL ||
    process.env.NEXT_PUBLIC_API_BASE_URL ||
    "http://127.0.0.1:8080";
  return url.replace(/\/+$/, "");
}

/**
 * Detect when a BFF route accidentally calls back into itself through Nginx
 * (for example, when API_BASE_URL is unset on EC2 and falls back to the public
 * NEXT_PUBLIC_API_BASE_URL domain). Breaking immediately avoids infinite loops.
 */
export function isSelfProxyLoop(request: Request): boolean {
  return request.headers.get(BFF_PROXY_HEADER) === "1";
}

/**
 * Warn in server logs when the resolved upstream backend origin matches the
 * incoming request origin, which causes /api/auth/* requests to loop back into Next.js.
 */
export function isUpstreamSameOrigin(request: Request, backendBaseUrl: string): boolean {
  try {
    const incomingHost =
      request.headers.get("x-forwarded-host")?.split(",")[0].trim() ||
      request.headers.get("host")?.split(",")[0].trim() ||
      new URL(request.url).host;
    const upstreamHost = new URL(backendBaseUrl).host;
    return Boolean(incomingHost) && incomingHost.toLowerCase() === upstreamHost.toLowerCase();
  } catch {
    return false;
  }
}

/**
 * Derive cookie Secure flag from the actual request protocol so HttpOnly cookies
 * work on both HTTPS (Vercel/TLS ALB/Nginx) and plain HTTP (EC2 IP / localhost).
 */
export function isSecureRequest(request?: Request): boolean {
  if (process.env.COOKIE_SECURE === "true") return true;
  if (process.env.COOKIE_SECURE === "false") return false;
  if (!request) return false;

  const forwardedProto = request.headers.get("x-forwarded-proto");
  if (forwardedProto) {
    return forwardedProto.split(",")[0].trim().toLowerCase() === "https";
  }

  try {
    return new URL(request.url).protocol === "https:";
  } catch {
    return false;
  }
}

export function authCookieOptions(maxAgeSeconds: number, request?: Request) {
  return {
    httpOnly: true,
    sameSite: "lax" as const,
    secure: isSecureRequest(request),
    path: "/",
    maxAge: maxAgeSeconds,
  };
}
