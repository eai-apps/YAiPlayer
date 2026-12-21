import "core-js/stable";
import "whatwg-fetch";
import "abortcontroller-polyfill/dist/abortcontroller-polyfill-only";

if (typeof Promise === "undefined") {
  throw new Error("Promise polyfill missing");
}
