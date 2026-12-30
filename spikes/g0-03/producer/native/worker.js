// Minimal browser Worker smoke resource, not ASR.
self.onmessage = async () => {
  const response = await fetch(new URL("./g0stub.wasm", self.location.href));
  const { instance } = await WebAssembly.instantiate(await response.arrayBuffer());
  self.postMessage(instance.exports.stub_value());
};
