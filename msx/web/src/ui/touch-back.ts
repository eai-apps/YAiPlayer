import { h } from "./dom";
import { icon } from "./icons";
import { L } from "../app/i18n";

/** A Back button for touch screens, shown while there is somewhere to go back to. */
export function touchBack(root: HTMLElement, back: () => void, can: () => boolean): void {
  var b = h("tback off", icon("back"), h("", L("Назад", "Back", "Zurück", "Назад")));
  var wait = 0, draw = function (): void {
    wait = 0;
    var off = !can();
    if (b.classList.contains("off") !== off) b.classList.toggle("off");
    if (root.lastChild !== b) root.appendChild(b); // above whatever was opened last
    document.documentElement.classList[off ? "remove" : "add"]("has-back");
  };
  b.addEventListener("click", function (e) { e.stopPropagation(); back(); });
  root.appendChild(b);
  new MutationObserver(function () { if (!wait) wait = window.setTimeout(draw, 60); }).observe(root, { childList: true, subtree: true });
  draw();
}
