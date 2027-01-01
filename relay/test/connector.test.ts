import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import { phoneConnectorKey } from "../src/connector.ts";

describe("Phone connector key", () => {
  it("matches HMAC-SHA256(device token, 'lyfra-connector-v1') as the phone computes it", async () => {
    const token = "test-device-token-123";
    const expected = createHmac("sha256", token).update("lyfra-connector-v1").digest("hex");
    assert.equal(await phoneConnectorKey(token), expected);
    assert.notEqual(await phoneConnectorKey("other-token"), expected);
  });
});
