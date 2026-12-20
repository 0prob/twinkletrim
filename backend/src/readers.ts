import Anthropic from "@anthropic-ai/sdk";
import { SYSTEM, SCHEMA, prompt, looksLikeAnalysis } from "./facade.ts";

/** A vision model that turns one façade photo into the app's FacadeAnalysis JSON. */
export interface Reader {
  name: string;
  analyze(jpegBase64: string, context: string): Promise<unknown>;
}

export class ReaderError extends Error {
  readonly status: number;
  constructor(message: string, status: number) { super(message); this.status = status; }
}

function parseAnalysis(raw: string): unknown {
  const clean = raw.trim().replace(/^```(?:json)?\s*/i, "").replace(/\s*```$/, "").trim();
  let parsed: unknown;
  try {
    parsed = JSON.parse(clean);
  } catch {
    throw new ReaderError("Unexpected reading", 502);
  }
  if (!looksLikeAnalysis(parsed)) throw new ReaderError("Unexpected reading", 502);
  return parsed;
}

/**
 * Claude, through the official SDK. Credentials come from the environment: ANTHROPIC_API_KEY from
 * Secret Manager, or Workload Identity Federation (ANTHROPIC_FEDERATION_RULE_ID etc.) on Cloud Run.
 * Refusals are retried server-side on a fallback model ("fallbacks": "default").
 */
export class ClaudeReader implements Reader {
  readonly name = "Claude";
  private client = new Anthropic({ timeout: 170_000 });

  async analyze(jpegBase64: string, context: string): Promise<unknown> {
    let res;
    try {
      res = await this.client.beta.messages.create({
        model: "claude-opus-5-5",
        max_tokens: 16000,
        betas: ["server-side-fallback-2026-07-01"],
        fallbacks: "default",
        system: SYSTEM,
        output_config: { effort: "medium", format: { type: "json_schema", schema: SCHEMA } },
        messages: [{
          role: "user",
          content: [
            { type: "image", source: { type: "base64", media_type: "image/jpeg", data: jpegBase64 } },
            { type: "text", text: prompt(context) },
          ],
        }],
      } as Anthropic.Beta.Messages.MessageCreateParamsNonStreaming);
    } catch (e) {
      if (e instanceof Anthropic.RateLimitError) throw new ReaderError("Claude is busy — try again in a minute", 503);
      if (e instanceof Anthropic.AuthenticationError) throw new ReaderError("Photo reading is unavailable", 503);
      if (e instanceof Anthropic.BadRequestError) throw new ReaderError("That photo couldn't be read", 422);
      if (e instanceof Anthropic.APIError) throw new ReaderError("Claude error " + e.status, 502);
      throw e;
    }
    if (res.stop_reason === "refusal") throw new ReaderError("The AI declined to analyze this image", 422);
    const text = res.content.flatMap((b) => (b.type === "text" ? [b.text] : [])).join("");
    return parseAnalysis(text);
  }
}

/** Gemini over its REST API with the server's own key (paid tier: photos are not used for training). */
export class GeminiReader implements Reader {
  readonly name = "Gemini";
  private key: string;
  private model: string;
  constructor(key: string, model = process.env.GEMINI_MODEL || "gemini-flash-latest") { this.key = key; this.model = model; }

  async analyze(jpegBase64: string, context: string): Promise<unknown> {
    const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${this.model}:generateContent`, {
      method: "POST",
      headers: { "content-type": "application/json", "x-goog-api-key": this.key },
      signal: AbortSignal.timeout(120_000),
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: SYSTEM }] },
        contents: [{ role: "user", parts: [{ inlineData: { mimeType: "image/jpeg", data: jpegBase64 } }, { text: prompt(context) }] }],
        generationConfig: { responseMimeType: "application/json", responseJsonSchema: SCHEMA, temperature: 0.2 },
      }),
    });
    if (!r.ok) throw new ReaderError(r.status === 429 ? "Gemini is busy — try again in a minute" : "Gemini error " + r.status, r.status === 429 ? 503 : 502);
    const body = (await r.json()) as { candidates?: { content?: { parts?: { text?: string; thought?: boolean }[] } }[] };
    const text = (body.candidates?.[0]?.content?.parts ?? []).filter((p) => !p.thought).map((p) => p.text ?? "").join("");
    return parseAnalysis(text);
  }
}

/** Gemini first when the server has a key (cheaper), Claude as the fallback or the only reader. */
export function readers(env = process.env): Reader[] {
  const out: Reader[] = [];
  if (env.GEMINI_API_KEY) out.push(new GeminiReader(env.GEMINI_API_KEY));
  if (env.ANTHROPIC_API_KEY || env.ANTHROPIC_FEDERATION_RULE_ID) out.push(new ClaudeReader());
  return out;
}
