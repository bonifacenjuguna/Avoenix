// Verifies a Google ID token by asking Google (tokeninfo). The token proves who signed in; it is never stored.
export async function verifyIdToken(idToken) {
  const want = process.env.GOOGLE_WEB_CLIENT_ID || '';
  if (!want) throw Object.assign(new Error('google_client_not_configured'), { code: 'google_client_not_configured' });
  if (typeof idToken !== 'string' || idToken.length < 100 || idToken.length > 4096 || idToken.split('.').length !== 3) throw Object.assign(new Error('bad_token'), { code: 'bad_token' });
  const res = await fetch(`https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(idToken)}`);
  if (!res.ok) throw Object.assign(new Error('token_rejected'), { code: 'token_rejected' });
  const t = await res.json();
  const issuerOk = t.iss === 'https://accounts.google.com' || t.iss === 'accounts.google.com';
  if (!issuerOk || t.aud !== want || !t.sub || Number(t.exp) * 1000 < Date.now()) throw Object.assign(new Error('token_rejected'), { code: 'token_rejected' });
  return {
    sub: String(t.sub),
    email: t.email ? String(t.email) : '',
    emailVerified: t.email_verified === true || t.email_verified === 'true',
    name: t.name ? String(t.name) : '',
    picture: t.picture ? String(t.picture) : '',
  };
}
