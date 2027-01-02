export function exitToHost(): void {
  try {
    var w = window as any;
    if (w.tizen && w.tizen.application) {
      w.tizen.application.getCurrentApplication().exit();
      return;
    }
  } catch (e) { /* ignore */ }
  try {
    // our own LG app (inside Media Station X the way back is the history below)
    if ((window as any).YAI_W && /web0s|webos/i.test(navigator.userAgent)) {
      window.close();
      return;
    }
  } catch (e1) { /* ignore */ }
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
