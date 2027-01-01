import { test } from "node:test";
import assert from "node:assert";
import { iconResponse, serverIcons } from "../src/icon.ts";

test("icon routes serve the logo, other paths fall through", async () => {
  const png = iconResponse("/icon.png")!;
  assert.equal(png.headers.get("Content-Type"), "image/png");
  const b = new Uint8Array(await png.arrayBuffer());
  assert.deepEqual([...b.slice(1, 4)], [0x50, 0x4e, 0x47]); // "PNG"
  assert.equal(iconResponse("/favicon.ico")!.headers.get("Content-Type"), "image/x-icon");
  assert.equal(iconResponse("/apple-touch-icon.png")!.headers.get("Content-Type"), "image/png");
  assert.ok((await iconResponse("/icon.svg")!.text()).startsWith("<svg"));
  assert.equal(iconResponse("/mcp"), null);
  assert.equal(serverIcons("https://x.dev")[0].src, "https://x.dev/icon.png");
});
