import { Inflate } from "pako";
import { runOrder, holdWork } from "../data/guide-store";
var me: any = self;
me.onmessage = function (e: any) {
  if (e.data.hold !== undefined) { holdWork(e.data.hold); return; }
  runOrder(e.data, Inflate as any, 0).then(function (m) { me.postMessage({ src: e.data.src, meta: m }); }, function (x) { me.postMessage({ src: e.data.src, err: String((x && x.message) || x) }); });
};
