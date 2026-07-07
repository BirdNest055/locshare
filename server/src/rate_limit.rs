use std::collections::HashMap;
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub struct RateLimiter {
    connections_per_ip: Mutex<HashMap<String, usize>>,
}

impl RateLimiter {
    pub fn new() -> Self {
        Self {
            connections_per_ip: Mutex::new(HashMap::new()),
        }
    }

    /// Max 10 concurrent connections per IP.
    pub fn check_connection(&self, ip: &str) -> bool {
        let mut map = self.connections_per_ip.lock().unwrap();
        let count = map.entry(ip.to_string()).or_insert(0);
        if *count >= 10 {
            return false;
        }
        *count += 1;
        true
    }

    pub fn release_connection(&self, ip: &str) {
        let mut map = self.connections_per_ip.lock().unwrap();
        if let Some(count) = map.get_mut(ip) {
            *count = count.saturating_sub(1);
            if *count == 0 {
                map.remove(ip);
            }
        }
    }
}

/// Per-message rate limit: 1 message per second per connection.
pub struct MsgRateLimit {
    last_msg: Mutex<Option<Instant>>,
}

impl MsgRateLimit {
    pub fn new() -> Self {
        Self {
            last_msg: Mutex::new(None),
        }
    }

    pub fn check(&self) -> bool {
        let mut last = self.last_msg.lock().unwrap();
        let now = Instant::now();
        if let Some(t) = *last {
            if now.duration_since(t) < Duration::from_secs(1) {
                return false;
            }
        }
        *last = Some(now);
        true
    }
}
