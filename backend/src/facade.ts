// The façade-reading prompt and JSON schema. Keep in step with the app's FacadeSpec
// (app/src/main/java/com/twinkletrim/app/data/FacadeAnalyzer.kt): the app parses this exact shape.

export const SYSTEM =
  "You are an architectural vision assistant for a holiday-decor visualizer. Return only geometry that matches what is visible in the photo.";

export function prompt(context: string): string {
  return `Map this home's street-facing façade so holiday lights and decor can be drawn exactly on it.
Known property data: ${context}

Coordinates: normalized to the image, x and y in [0,1], origin top-left, y grows downward.
- eaves: each horizontal gutter/fascia run where icicle lights would hang (left→right points).
- rakes: each sloped roof edge of a gable, from eave corner up to the apex (include both sides of every visible gable, including dormers and porch gables).
- peaks: apex point of every gable, highest first.
- windows, doors (front entry only), garageDoors: tight boxes. Include every clearly visible window on the façade.
- columns: porch posts as a 2-point line bottom→top. porchBeams: porch header/beam line left→right.
- shrubs: bushes/hedges in front of the house as ellipses (skip trees taller than the eaves).
- wallSpots: 0-4 blank wall areas good for a hanging snowflake/star motif.
- houseLeft/houseRight: x extent of the main house body (exclude garage only if it is detached).
Trace the real roofline precisely – this geometry is where every bulb is placed.
If the house is hidden (trees, vehicles, wrong building) set houseVisible=false and give your best estimate.
architecture: one of COLONIAL, RANCH, CRAFTSMAN, CAPE_COD, VICTORIAN, TUDOR, MODERN, CONTEMPORARY, FARMHOUSE, MEDITERRANEAN, SPLIT_LEVEL, TOWNHOUSE, COTTAGE, BUNGALOW, A_FRAME.
roofType: one of GABLE, HIP, FLAT, CROSS_GABLE, GAMBREL, MANSARD. Colors as #RRGGBB of the main siding and trim.`;
}

const num = { type: "number" };
const obj = (props: Record<string, unknown>) => ({
  type: "object",
  additionalProperties: false,
  required: Object.keys(props),
  properties: props,
});
const pt = obj({ x: num, y: num });
const box = obj({ l: num, t: num, r: num, b: num });
const line = obj({ points: { type: "array", items: pt } });
const oval = obj({ cx: num, cy: num, rx: num, ry: num });
const arr = (items: unknown) => ({ type: "array", items });

export const SCHEMA = obj({
  houseVisible: { type: "boolean" },
  architecture: { type: "string" },
  stories: { type: "integer" },
  roofType: { type: "string" },
  bodyColorHex: { type: "string" },
  trimColorHex: { type: "string" },
  hasPorch: { type: "boolean" },
  hasGarage: { type: "boolean" },
  houseLeft: num,
  houseRight: num,
  eaves: arr(line),
  rakes: arr(line),
  peaks: arr(pt),
  windows: arr(box),
  doors: arr(box),
  garageDoors: arr(box),
  columns: arr(line),
  porchBeams: arr(line),
  shrubs: arr(oval),
  wallSpots: arr(pt),
  notes: { type: "string" },
});

/** Cheap shape check before handing model output to the app (which rejects anything else anyway). */
export function looksLikeAnalysis(v: unknown): boolean {
  if (!v || typeof v !== "object") return false;
  const o = v as Record<string, unknown>;
  return typeof o.houseVisible === "boolean" && Array.isArray(o.eaves) && Array.isArray(o.windows) && typeof o.houseLeft === "number";
}
