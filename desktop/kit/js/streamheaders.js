// @ts-check
// What a playlist says a channel must be asked with: a User-Agent and a
// Referer, without which some servers answer 403. A page cannot set either on
// a fetch, let alone on a media element, so the browser does it, by a session
// rule of declarativeNetRequest, as for a Stalker portal (js/stalker.js).
//
// One rule per host the streams are on, and one for the tab: an HLS channel's
// segments are often on another host than its playlist, and that host is not
// known before it is asked. The tab's rule yields to a host's own and goes
// when something without headers is played. Every rule is for the player's own
// requests alone and lasts until the browser closes or an account connects.
//
// An account may name a User-Agent of its own (Settings › Connection), for a
// provider that turns browsers away: then a third rule covers the hosts the
// account's lists come from, and the streams are asked with it like with a
// playlist's own headers, which win over it.

import { api } from './browser.js';

/** @typedef {{ userAgent?: string, referrer?: string }} StreamHeaders */

const HOST_RULES = 5000000;
const TAB_RULES = 7000000;
const ACCOUNT_RULE = 8000000;
/** @type {number|null} the tab's rule, while there is one */
let following = null;
/** Hosts a recording is asking with headers: their rule stays. */
const held = new Set();

/** Whether a text can be sent as a User-Agent: letters, digits and marks of ASCII. */
export const userAgentFits = (text) => /^[\x20-\x7e]*$/.test(text);

/**
 * What an item's stream is asked with: its own headers, and the account's
 * User-Agent where it names none. Undefined when there is nothing to say.
 * @param {{ headers?: StreamHeaders }} item
 * @param {{ type?: string, userAgent?: string }} config
 * @returns {StreamHeaders | undefined}
 */
export function headersFor(item, config) {
  const userAgent = config.type === 'stalker' ? '' : config.userAgent;
  return userAgent ? { userAgent, ...item.headers } : item.headers;
}

/**
 * The account's User-Agent on what is asked of its own hosts: the lists, the
 * guide, the films. Called when it connects, after the rules of the account
 * before it have gone (clearPortalRules in js/stalker.js).
 * @param {string} userAgent
 * @param {string[]} addresses
 */
export async function sendForAccount(userAgent, addresses) {
  const dnr = /** @type {any} */ (api)?.declarativeNetRequest;
  if (!userAgent || !dnr?.updateSessionRules) return;
  try {
    const hosts = [...new Set(addresses.filter(Boolean).map((address) => new URL(address).hostname))];
    if (!hosts.length) return;
    await dnr.updateSessionRules({
      removeRuleIds: [ACCOUNT_RULE],
      addRules: [{
        id: ACCOUNT_RULE, priority: 1,
        action: { type: 'modifyHeaders', requestHeaders: [{ header: 'User-Agent', operation: 'set', value: userAgent }] },
        condition: { requestDomains: hosts, initiatorDomains: [new URL(api.runtime.getURL('')).hostname], resourceTypes: ['xmlhttprequest', 'media', 'image', 'other'] },
      }],
    });
  } catch (err) {
    console.warn('[iptv] the account\'s User-Agent could not be set', err);
  }
}

function hash(text) {
  let h = 0x811c9dc5;
  for (let i = 0; i < text.length; i++) { h ^= text.charCodeAt(i); h = Math.imul(h, 0x01000193); }
  return (h >>> 0) % 1000000;
}

/**
 * The browser told what to send with the requests of a stream about to be
 * asked for. Without the browser's help the stream is asked for as it is.
 * `hold` is a recording's: what is watched meanwhile must not end it.
 * @param {StreamHeaders | null | undefined} headers
 * @param {string | null} url
 * @param {boolean} [hold]
 */
export async function sendWith(headers, url, hold = false) {
  const dnr = /** @type {any} */ (api)?.declarativeNetRequest;
  if (!headers || !url || !dnr?.updateSessionRules) return;
  try {
    const requestHeaders = [];
    if (headers.userAgent) requestHeaders.push({ header: 'User-Agent', operation: 'set', value: headers.userAgent });
    if (headers.referrer) requestHeaders.push({ header: 'Referer', operation: 'set', value: headers.referrer });
    if (!requestHeaders.length) return;
    const host = new URL(url).hostname;
    if (hold) held.add(host);
    const self = new URL(api.runtime.getURL('')).hostname;
    const rule = (id, priority, condition) => ({
      id, priority,
      action: { type: 'modifyHeaders', requestHeaders },
      condition: { ...condition, initiatorDomains: [self], resourceTypes: ['xmlhttprequest', 'media', 'other'] },
    });
    const addRules = [rule(HOST_RULES + hash(host), 3, { requestDomains: [host] })];
    const tab = await /** @type {any} */ (api).tabs?.getCurrent?.().catch(() => null);
    if (tab?.id >= 0) {
      following = TAB_RULES + (tab.id % 1000000);
      addRules.push(rule(following, 2, { tabIds: [tab.id], excludedRequestDomains: [host] }));
    }
    await dnr.updateSessionRules({ removeRuleIds: addRules.map((r) => r.id), addRules });
  } catch (err) {
    console.warn('[iptv] the stream\'s headers could not be set', err);
  }
}

/**
 * What plays next names no headers of its own: the tab's rule goes, and the
 * one of its host, where a channel with headers may have been before it.
 * @param {string | null} url
 */
export async function sendPlain(url) {
  if (following === null || !url) return;
  try {
    const host = new URL(url).hostname;
    const removeRuleIds = [following, ...(held.has(host) ? [] : [HOST_RULES + hash(host)])];
    await /** @type {any} */ (api).declarativeNetRequest.updateSessionRules({ removeRuleIds });
  } catch (err) { console.warn('[iptv] the stream\'s headers could not be taken back', err); }
}
