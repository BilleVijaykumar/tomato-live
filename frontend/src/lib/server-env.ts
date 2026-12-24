export const AUTH_COOKIE_NAME = "tomato_token";

export function getBackendBaseUrl(): string {
  const url =
    process.env.API_BASE_URL ||
    process.env.NEXT_PUBLIC_API_BASE_URL ||
    "http://localhost:8080";
  return url.replace(/\/+$/, "");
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
