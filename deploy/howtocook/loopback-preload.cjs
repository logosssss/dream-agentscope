// Force howtocook-mcp's HTTP server to bind loopback only.
// Upstream 0.2.2 calls httpServer.listen(PORT, cb) without a host, which listens on all interfaces.
const net = require('node:net');

const originalListen = net.Server.prototype.listen;
net.Server.prototype.listen = function patchedListen(...args) {
  if (typeof args[0] === 'number' && (args.length === 1 || typeof args[1] === 'function')) {
    args.splice(1, 0, '127.0.0.1');
  }
  return originalListen.apply(this, args);
};
