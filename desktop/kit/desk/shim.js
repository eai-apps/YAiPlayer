// The web player was written as a browser extension. In the desktop app it is a page of the app's
// own scheme (yai-kit://), so this gives it what it asked of the browser: its storage, its permissions, the
// header rules of a portal and a way to any provider (/kit-net). Loaded before everything else.
(function () {
  'use strict';

  // ------------------------------------------------------------ storage
  var DB = 'yai-kit-storage';
  var opened = null;
  function database() {
    if (!opened) {
      opened = new Promise(function (resolve, reject) {
        var request = indexedDB.open(DB, 1);
        request.onupgradeneeded = function () { request.result.createObjectStore('kv'); };
        request.onsuccess = function () { resolve(request.result); };
        request.onerror = function () { reject(request.error); };
      });
    }
    return opened;
  }
  var cache = null;
  var loading = null;
  function all() {
    if (cache) return Promise.resolve(cache);
    if (!loading) {
      loading = database().then(function (db) {
        return new Promise(function (resolve, reject) {
          var map = new Map();
          var request = db.transaction('kv').objectStore('kv').openCursor();
          request.onsuccess = function () {
            var cursor = request.result;
            if (!cursor) { cache = map; resolve(map); return; }
            map.set(cursor.key, cursor.value);
            cursor.continue();
          };
          request.onerror = function () { reject(request.error); };
        });
      });
    }
    return loading;
  }
  function write(change) {
    return database().then(function (db) {
      return new Promise(function (resolve, reject) {
        var tx = db.transaction('kv', 'readwrite');
        change(tx.objectStore('kv'));
        tx.oncomplete = function () { resolve(); };
        tx.onerror = tx.onabort = function () { reject(tx.error || new Error('storage')); };
      });
    });
  }
  var listeners = new Set();
  function copy(value) { return value === undefined ? undefined : structuredClone(value); }
  function tell(changes) {
    if (!Object.keys(changes).length) return;
    listeners.forEach(function (listener) {
      try { listener(changes, 'local'); } catch (err) { console.error(err); }
    });
  }
  var local = {
    get: function (keys) {
      return all().then(function (map) {
        var out = {};
        if (keys === null || keys === undefined) map.forEach(function (value, key) { out[key] = copy(value); });
        else if (typeof keys === 'string' || Array.isArray(keys)) {
          [].concat(keys).forEach(function (key) { if (map.has(key)) out[key] = copy(map.get(key)); });
        } else {
          Object.keys(keys).forEach(function (key) { out[key] = copy(map.has(key) ? map.get(key) : keys[key]); });
        }
        return out;
      });
    },
    set: function (items) {
      return all().then(function (map) {
        var changes = {};
        Object.keys(items).forEach(function (key) {
          if (items[key] === undefined) return;
          changes[key] = { oldValue: map.get(key), newValue: copy(items[key]) };
          map.set(key, copy(items[key]));
        });
        return write(function (store) {
          Object.keys(changes).forEach(function (key) { store.put(map.get(key), key); });
        }).then(function () { tell(changes); });
      });
    },
    remove: function (keys) {
      return all().then(function (map) {
        var changes = {};
        [].concat(keys).forEach(function (key) {
          if (!map.has(key)) return;
          changes[key] = { oldValue: map.get(key) };
          map.delete(key);
        });
        return write(function (store) {
          Object.keys(changes).forEach(function (key) { store.delete(key); });
        }).then(function () { tell(changes); });
      });
    },
    clear: function () { return all().then(function (map) { return local.remove(Array.from(map.keys())); }); },
  };

  // ------------------------------------------------------- header rules
  var rules = [];
  function hostIn(host, domains) {
    return domains.some(function (domain) { return host === domain || host.endsWith('.' + domain); });
  }
  /** What the rules set on a request to this address: {Name: value}. */
  function headersFor(address) {
    var host;
    try { host = new URL(address).hostname; } catch (e) { return {}; }
    var out = {};
    rules.slice().sort(function (a, b) { return (a.priority || 1) - (b.priority || 1); }).forEach(function (rule) {
      var condition = rule.condition || {};
      // Rules for a browser tab have no meaning here.
      if (condition.tabIds) return;
      if (condition.requestDomains && !hostIn(host, condition.requestDomains)) return;
      (rule.action.requestHeaders || []).forEach(function (header) {
        if (header.operation === 'set') out[header.header] = header.value;
      });
    });
    return out;
  }

  // ------------------------------------------------------------ network
  var direct = window.fetch.bind(window);
  var served = [];
  window.fetch = function (input, init) {
    var request;
    try { request = new Request(input, init); } catch (e) { return Promise.reject(e); }
    var address = request.url;
    for (var i = 0; i < served.length; i++) {
      var answer = served[i](address);
      if (answer) return answer;
    }
    if (!/^https?:/i.test(address) || new URL(address).origin === location.origin) return direct(request);
    var sent = {};
    request.headers.forEach(function (value, name) { sent[name] = value; });
    var fixed = headersFor(address);
    Object.keys(fixed).forEach(function (name) { sent[name.toLowerCase()] = fixed[name]; });
    var lines = Object.keys(sent).map(function (name) { return name + ': ' + sent[name]; }).join('\n');
    var body = request.method === 'GET' || request.method === 'HEAD' ? Promise.resolve(undefined) : request.arrayBuffer();
    return body.then(function (bytes) {
      return direct('/kit-net?u=' + encodeURIComponent(address), {
        method: request.method,
        headers: { 'x-yai-headers': encodeURIComponent(lines) },
        body: bytes,
        signal: request.signal,
        cache: 'no-store',
      });
    }).then(function (response) {
      // What a browser says of a server it could not reach.
      if (response.headers.get('x-yai-unreached')) throw new TypeError('Failed to fetch');
      var final = response.headers.get('x-yai-url') || address;
      Object.defineProperty(response, 'url', { value: final });
      Object.defineProperty(response, 'redirected', { value: final !== address });
      return response;
    });
  };

  // ---------------------------------------------------------- extension
  var version = '1.0';
  var yes = function () { return Promise.resolve(true); };
  window.chrome = window.chrome || {};
  Object.assign(window.chrome, {
    storage: {
      local: local,
      onChanged: {
        addListener: function (listener) { listeners.add(listener); },
        removeListener: function (listener) { listeners.delete(listener); },
      },
    },
    permissions: { contains: yes, request: yes, remove: yes, onAdded: { addListener: function () {} } },
    runtime: {
      getURL: function (path) { return location.origin + '/kit/' + String(path || '').replace(/^\//, ''); },
      getManifest: function () { return { version: version }; },
      reload: function () { location.reload(); },
      sendMessage: function () { return Promise.resolve(); },
    },
    declarativeNetRequest: {
      getSessionRules: function () { return Promise.resolve(rules.slice()); },
      updateSessionRules: function (change) {
        var gone = new Set(change.removeRuleIds || []);
        rules = rules.filter(function (rule) { return !gone.has(rule.id); }).concat(change.addRules || []);
        return Promise.resolve();
      },
    },
  });

  // ---------------------------------------------------------------- app
  // The app is the page around this one: it owns the sources and the player.
  function post(message) { window.parent.postMessage({ yaiKit: message }, '*'); }
  var asked = new Map();
  var lastAsk = 0;
  window.addEventListener('message', function (event) {
    if (event.source !== window.parent) return;
    var data = event.data && event.data.yaiKit;
    if (!data) return;
    if (data.kind === 'answer') {
      var waiting = asked.get(data.id);
      asked.delete(data.id);
      if (waiting) waiting(data.value);
    } else if (data.kind === 'event') {
      window.dispatchEvent(new CustomEvent(data.name, { detail: data.detail }));
    }
  });
  window.TvShell = { postMessage: function (text) { post(JSON.parse(text)); } };
  function say() { window.TvShell.postMessage(JSON.stringify(Array.prototype.slice.call(arguments))); }
  window.close = function () { say('exitApp'); };
  window.__yaiKit = {
    say: say,
    ask: function (name, value) {
      return new Promise(function (resolve) {
        var id = ++lastAsk;
        asked.set(id, resolve);
        post(['ask', id, name, value === undefined ? null : value]);
      });
    },
    headersFor: headersFor,
    /** A handler for addresses of the app's own (a playlist that came from a file). */
    serve: function (handler) { served.push(handler); },
    storage: local,
  };
})();
