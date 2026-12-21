export function exitToHost(): void {
  try {
    var w = window as any;
    if (w.tizen && w.tizen.application) {
      w.tizen.application.getCurrentApplication().exit();
      return;
    }
  } catch (e) { /* ignore */ }
  try {
    if (history.length > 1) {
      history.back();
      return;
    }
  } catch (e2) { /* ignore */ }
  try {
    location.replace("https://msx.benzac.de/");
  } catch (e3) {
    location.href = "about:blank";
  }
}
