package io.github.b077as.jolt.internal;

/** The page-side half of {@link PageTerminals}: {@code jolt.terminal}. */
final class TerminalScript {

    private TerminalScript() {}

    static String build() {
        return """
                (() => {
                  if (!window.jolt || window.__joltTerminal || window.top !== window) return;
                  const ENCODER = new TextEncoder(), DECODER = new TextDecoder();
                  const DOCUMENT = Math.random().toString(36).slice(2) + Date.now().toString(36);
                  const CHUNK = 65536, HISTORY = 262144;
                  let channel = null, nextRequest = 1, listening = false;
                  const requests = new Map(), terminals = new Map(), openListeners = new Set(), unclaimed = [];

                  const send = (type, id, payload) => {
                    const body = payload || new Uint8Array(0);
                    const frame = new Uint8Array(5 + body.length);
                    frame[0] = type;
                    new DataView(frame.buffer).setUint32(1, id);
                    frame.set(body, 5);
                    return !!channel && channel.send(frame);
                  };
                  const size = (columns, rows) => {
                    const b = new Uint8Array(4), v = new DataView(b.buffer);
                    v.setUint16(0, columns);
                    v.setUint16(2, rows);
                    return b;
                  };
                  const call = (callback, value) => {
                    try { callback(value); } catch (e) { console.error(e); }
                  };
                  const bounded = (n, fallback) => Math.max(1, Math.min(1000, Math.floor(Number(n)) || fallback));

                  const create = (id, shell) => {
                    const early = [], history = [], unconfirmed = new Set(), exitListeners = new Set();
                    let receiver = null, historyBytes = 0, exitCode = null, closed = false;
                    const acknowledge = (bytes) => {
                      if (closed) return;
                      const b = new Uint8Array(4);
                      new DataView(b.buffer).setUint32(0, bytes);
                      send(8, id, b);
                    };
                    // each piece is acknowledged once: when it is drawn, or when the receiver that has it is detached
                    const deliver = (bytes) => {
                      history.push(bytes);
                      historyBytes += bytes.length;
                      while (historyBytes > HISTORY && history.length > 1) historyBytes -= history.shift().length;
                      const piece = { length: bytes.length };
                      unconfirmed.add(piece);
                      receiver.write(bytes, () => { if (unconfirmed.delete(piece)) acknowledge(piece.length); });
                    };
                    const consume = (write, after, listen) => {
                      if (receiver) throw new Error('this terminal already has a receiver: call detach() first');
                      const current = receiver = { write, after, subscriptions: [] };
                      const past = history.slice();
                      past.forEach((bytes) => write(bytes, () => {}));
                      // listening starts behind what was shown before, so that the questions in it are not answered twice
                      const start = () => { if (receiver === current) current.subscriptions.push(...listen()); };
                      if (past.length) after(start); else start();
                      early.splice(0).forEach(deliver);
                    };
                    const detach = () => {
                      const old = receiver;
                      if (!old) return;
                      receiver = null;
                      old.subscriptions.splice(0).forEach((s) => { if (s && s.dispose) s.dispose(); });
                      unconfirmed.forEach((piece) => acknowledge(piece.length));
                      unconfirmed.clear();
                    };
                    const write = (data) => {
                      if (closed) return;
                      const bytes = typeof data === 'string' ? ENCODER.encode(data) : new Uint8Array(data);
                      for (let i = 0; i < bytes.length; i += CHUNK) send(5, id, bytes.subarray(i, i + CHUNK));
                    };
                    const resize = (columns, rows) => {
                      if (!closed) send(6, id, size(bounded(columns, 80), bounded(rows, 24)));
                    };
                    const finish = (code) => {
                      exitCode = code;
                      const tell = () => [...exitListeners].forEach((cb) => call(cb, code));
                      if (receiver) receiver.after(tell); else tell();
                    };
                    const terminal = Object.freeze({
                      shell,
                      write,
                      resize,
                      onData: (callback) => {
                        consume((bytes, done) => { call(callback, bytes); done(); }, (then) => then(), () => []);
                        return terminal;
                      },
                      attach: (xterm) => {
                        consume((bytes, done) => xterm.write(bytes, done), (then) => xterm.write('', then), () => {
                          const typing = [xterm.onData(write)];
                          if (xterm.onBinary) {
                            typing.push(xterm.onBinary((s) => write(Uint8Array.from(s, (c) => c.charCodeAt(0) & 255))));
                          }
                          return typing;
                        });
                        receiver.subscriptions.push(xterm.onResize((e) => resize(e.cols, e.rows)));
                        resize(xterm.cols, xterm.rows);
                        return terminal;
                      },
                      detach,
                      onExit: (callback) => {
                        exitListeners.add(callback);
                        if (exitCode !== null) call(callback, exitCode);
                        return () => exitListeners.delete(callback);
                      },
                      close: () => {
                        if (closed) return;
                        send(7, id);
                        closed = true;
                        terminals.delete(id);
                        detach();
                      },
                    });
                    terminals.set(id, { terminal, output: (bytes) => (receiver ? deliver(bytes) : early.push(bytes)), finish });
                    return terminal;
                  };

                  const settle = (id) => {
                    const request = requests.get(id);
                    requests.delete(id);
                    return request;
                  };

                  const receive = (buffer) => {
                    const view = new DataView(buffer);
                    const type = view.getUint8(0), id = view.getUint32(1);
                    const body = new Uint8Array(buffer, 5);
                    if (type === 15) {
                      const t = terminals.get(id);
                      if (t) t.output(body);
                    } else if (type === 16) {
                      const t = terminals.get(id);
                      if (t) { terminals.delete(id); t.finish(view.getInt32(5)); }
                    } else if (type === 11) {
                      const request = settle(id);
                      if (request) request.resolve(JSON.parse(DECODER.decode(body)));
                    } else if (type === 12) {
                      const request = settle(id);
                      const terminal = create(view.getUint32(5), Object.freeze(JSON.parse(DECODER.decode(new Uint8Array(buffer, 9)))));
                      if (request) request.resolve(terminal); else terminal.close();
                    } else if (type === 13) {
                      const request = settle(id);
                      if (request) request.reject(new Error(DECODER.decode(body)));
                    } else if (type === 14) {
                      const terminal = create(id, Object.freeze(JSON.parse(DECODER.decode(body))));
                      if (openListeners.size) openListeners.forEach((cb) => call(cb, terminal)); else unclaimed.push(terminal);
                    }
                  };

                  const connect = () => {
                    if (!channel) {
                      channel = jolt.channel('jolt.terminal');
                      channel.onOpen(() => {
                        send(1, 0, ENCODER.encode(DOCUMENT));
                        if (listening) send(2, 0);
                      });
                      channel.onMessage(receive);
                      channel.onClose(() => {
                        for (const request of requests.values()) request.reject(new Error('the connection to the app was lost'));
                        requests.clear();
                      });
                    }
                    if (channel.isOpen) return Promise.resolve();
                    return new Promise((resolve, reject) => {
                      const timer = setTimeout(() => { off(); reject(new Error('terminals are not available')); }, 10000);
                      const off = channel.onOpen(() => { clearTimeout(timer); off(); resolve(); });
                    });
                  };

                  const ask = async (type, payload) => {
                    await connect();
                    const id = nextRequest++;
                    const answer = new Promise((resolve, reject) => requests.set(id, { resolve, reject }));
                    if (!send(type, id, payload)) {
                      requests.delete(id);
                      throw new Error('the app is not connected');
                    }
                    return answer;
                  };

                  const open = (shell, options) => {
                    const name = ENCODER.encode(shell == null ? '' : String(typeof shell === 'object' ? shell.id : shell));
                    const folder = ENCODER.encode(options && options.directory ? String(options.directory) : '');
                    const payload = new Uint8Array(6 + name.length + folder.length);
                    payload.set(size(bounded(options && options.cols, 80), bounded(options && options.rows, 24)));
                    new DataView(payload.buffer).setUint16(4, name.length);
                    payload.set(name, 6);
                    payload.set(folder, 6 + name.length);
                    return ask(4, payload);
                  };

                  const onOpen = (callback) => {
                    openListeners.add(callback);
                    unclaimed.splice(0).forEach((t) => call(callback, t));
                    if (!listening) {
                      listening = true;
                      if (channel && channel.isOpen) send(2, 0); else connect().catch((e) => console.error(e));
                    }
                    return () => openListeners.delete(callback);
                  };

                  Object.defineProperty(window, '__joltTerminal', {
                    value: Object.freeze({ shells: () => ask(3), open, onOpen }),
                  });
                })();
                """;
    }
}
