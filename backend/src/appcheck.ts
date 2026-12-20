import { initializeApp, getApps } from "firebase-admin/app";
import { getAppCheck } from "firebase-admin/app-check";

/**
 * Firebase App Check (Play Integrity on Android): proves the request comes from the real app on a
 * real device, so the server's model keys can't be used as a free general proxy.
 * Returns the verified app id, or null. APP_CHECK=off skips it for local development only.
 */
export async function verifyAppCheck(token: string | undefined): Promise<string | null> {
  if (process.env.APP_CHECK === "off") return "dev";
  if (!token) return null;
  if (getApps().length === 0) initializeApp(); // Cloud Run: project and credentials from the service account
  try {
    // Both endpoints cost money per call, so each token is single-use (the app asks for limited-use
    // tokens): a token lifted from one request can't be replayed to run up the bill.
    const r = await getAppCheck().verifyToken(token, { consume: true });
    if (r.alreadyConsumed) return null;
    return r.appId;
  } catch {
    return null;
  }
}
