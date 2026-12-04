import { send, method } from '../_lib/http.js';
import { clearCookie } from '../_lib/session.js';
export default function handler(req, res) {
  if (!method(req, res, ['POST'])) return;
  send(res, 200, { ok: true }, { 'Set-Cookie': clearCookie() });
}
