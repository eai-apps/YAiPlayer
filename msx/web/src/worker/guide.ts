import { Inflate } from "pako";
import { runOrder } from "../data/guide-store";
var me: any = self;
me.onmessage = function (e: any) {
  runOrder(e.data, Inflate as any, 0).then(function (m) { me.postMessage({ src: e.data.src, meta: m }); }, function (x) { me.postMessage({ src: e.data.src, err: String((x && x.message) || x) }); });
};
