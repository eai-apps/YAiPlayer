export function mockStalkerHandshake() {
  return { token: "mock-stalker", channels: [{ id: "1", name: "Portal 1", cmd: "ffmpeg http://example/1" }] };
}
