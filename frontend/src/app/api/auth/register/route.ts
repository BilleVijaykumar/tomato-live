import { NextRequest, NextResponse } from "next/server";
import { AUTH_COOKIE_NAME, authCookieOptions, getBackendBaseUrl } from "@/lib/server-env";

export async function POST(request: NextRequest) {
  try {
    const body = await request.text();
    const upstream = await fetch(`${getBackendBaseUrl()}/api/auth/register`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body,
      cache: "no-store",
    });

    const data = await upstream.json().catch(() => ({}));
    if (!upstream.ok) {
      return NextResponse.json(data, { status: upstream.status });
    }

    const { token, expiresIn, ...user } = data as {
      token: string;
      expiresIn?: number;
      userId: string;
      actorId: string;
      name?: string;
      email: string;
      role: string;
    };

    const response = NextResponse.json({ user }, { status: 201 });
    response.cookies.set(AUTH_COOKIE_NAME, token, authCookieOptions(expiresIn ?? 86400, request));
    return response;
  } catch (err) {
    console.error(`[auth/register] upstream error targeting ${getBackendBaseUrl()}:`, err);
    return NextResponse.json(
      {
        code: "BACKEND_UNAVAILABLE",
        message: "Unable to connect to Tomato Live backend.",
      },
      { status: 503 }
    );
  }
}
