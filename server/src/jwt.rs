//! Google JWT verification (stub for dev mode).
//! In production: verify Google's Ed25519 signature on the JWT.
//! For dev: accept any token.

pub fn verify_token(_token: &str) -> bool {
    // TODO: implement real Google Play Billing JWT verification.
    // For dev mode, accept everything.
    true
}
