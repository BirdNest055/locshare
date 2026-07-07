//! LocShare Relay Server
//!
//! A stateless, zero-knowledge WebSocket relay for E2E encrypted location sharing.
//! - Stores NOTHING (in-memory channel routing only)
//! - Knows NO user identities, NO public keys, NO social graph
//! - For dev mode: no JWT auth (anyone can subscribe)
//! - Forwards encrypted bytes between subscribers of a random channel ID
//! - Rate limits: 1 msg/sec per connection, 10 connections per IP

use dashmap::DashMap;
use futures_util::{SinkExt, StreamExt};
use std::collections::HashSet;
use std::net::SocketAddr;
use std::sync::Arc;
use std::time::Instant;
use tokio::net::TcpListener;
use tokio::sync::Mutex;
use tokio_tungstenite::tungstenite::Message;
use tracing::{info, warn};

mod rate_limit;

use rate_limit::RateLimiter;

/// In-memory state: channel_id → set of WebSocket sender handles.
/// Dies on restart. That's fine — sessions are ephemeral.
type ChannelMap = Arc<DashMap<String, Arc<Mutex<HashSet<WebSocketPeer>>>>>;

#[derive(Clone)]
struct WebSocketPeer {
    id: usize,
    tx: tokio::sync::mpsc::UnboundedSender<Message>,
    ip: String,
}

impl PartialEq for WebSocketPeer {
    fn eq(&self, other: &Self) -> bool { self.id == other.id }
}
impl Eq for WebSocketPeer {}
impl std::hash::Hash for WebSocketPeer {
    fn hash<H: std::hash::Hasher>(&self, state: &mut H) { self.id.hash(state); }
}

static PEER_COUNTER: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

#[tokio::main]
async fn main() {
    tracing_subscriber::fmt::init();
    let addr: SocketAddr = "0.0.0.0:8766".parse().unwrap();
    let listener = TcpListener::bind(addr).await.expect("bind failed");
    info!("LocShare relay listening on ws://{}", addr);

    let channels: ChannelMap = Arc::new(DashMap::new());
    let rate_limiter = Arc::new(RateLimiter::new());

    while let Ok((stream, peer_addr)) = listener.accept().await {
        let ip = peer_addr.ip().to_string();
        let channels = channels.clone();
        let rate_limiter = rate_limiter.clone();

        if !rate_limiter.check_connection(&ip) {
            warn!("rate limit: too many connections from {}", ip);
            continue;
        }

        tokio::spawn(handle_connection(stream, ip, channels, rate_limiter));
    }
}

async fn handle_connection(
    stream: tokio::net::TcpStream,
    ip: String,
    channels: ChannelMap,
    rate_limiter: Arc<RateLimiter>,
) {
    let ws_stream = match tokio_tungstenite::accept_async(stream).await {
        Ok(ws) => ws,
        Err(e) => {
            warn!("WebSocket handshake failed from {}: {}", ip, e);
            rate_limiter.release_connection(&ip);
            return;
        }
    };

    let (mut ws_sink, mut ws_stream) = ws_stream.split();
    let (msg_tx, mut msg_rx) = tokio::sync::mpsc::unbounded_channel::<Message>();

    let peer_id = PEER_COUNTER.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let peer = WebSocketPeer {
        id: peer_id,
        tx: msg_tx,
        ip: ip.clone(),
    };

    // Writer task: forwards messages from msg_rx to the WebSocket sink
    let writer = tokio::spawn(async move {
        while let Some(msg) = msg_rx.recv().await {
            if ws_sink.send(msg).await.is_err() {
                break;
            }
        }
    });

    // First message must be subscribe
    let first = match ws_stream.next().await {
        Some(Ok(Message::Text(t))) => t,
        _ => {
            writer.abort();
            rate_limiter.release_connection(&ip);
            return;
        }
    };

    let req: serde_json::Value = match serde_json::from_str(&first) {
        Ok(v) => v,
        Err(_) => {
            let _ = peer.tx.send(Message::Text(r#"{"error":"invalid_json"}"#.into()));
            writer.abort();
            rate_limiter.release_connection(&ip);
            return;
        }
    };

    let action = req.get("action").and_then(|v| v.as_str()).unwrap_or("");
    let channel_id = req.get("channel").and_then(|v| v.as_str()).unwrap_or("");

    if action != "subscribe" || channel_id.is_empty() {
        let _ = peer.tx.send(Message::Text(r#"{"error":"expected_subscribe"}"#.into()));
        writer.abort();
        rate_limiter.release_connection(&ip);
        return;
    }

    // Subscribe
    let channel_peers = channels
        .entry(channel_id.to_string())
        .or_insert_with(|| Arc::new(Mutex::new(HashSet::new())))
        .clone();
    {
        let mut set = channel_peers.lock().await;
        set.insert(peer.clone());
    }
    info!("{} subscribed to channel {}", ip, channel_id);
    let _ = peer.tx.send(Message::Text(r#"{"status":"subscribed"}"#.into()));

    // Message loop
    let msg_rate = Arc::new(rate_limit::MsgRateLimit::new());
    while let Some(msg_result) = ws_stream.next().await {
        let msg_text = match msg_result {
            Ok(Message::Text(t)) => t,
            Ok(Message::Binary(b)) => String::from_utf8_lossy(&b).to_string(),
            Ok(Message::Close(_)) | Err(_) => break,
            _ => continue,
        };

        if !msg_rate.check() {
            let _ = peer.tx.send(Message::Text(r#"{"error":"rate_limited"}"#.into()));
            continue;
        }

        // Forward to all OTHER subscribers
        let set = channel_peers.lock().await;
        for other in set.iter() {
            if other.id != peer.id {
                let _ = other.tx.send(Message::Text(msg_text.clone()));
            }
        }
    }

    // Cleanup
    {
        let mut set = channel_peers.lock().await;
        set.remove(&peer);
        if set.is_empty() {
            channels.remove(&(channel_id.to_string()));
        }
    }
    rate_limiter.release_connection(&ip);
    writer.abort();
    info!("{} disconnected from channel {}", ip, channel_id);
}
