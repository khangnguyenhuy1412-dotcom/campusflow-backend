// Quick latency probe without k6: 50 concurrent "visitors" for 40 s, straight from this machine.
// Usage: node load-tests/node-probe.mjs [baseUrl]   (Node 18+; run the backend with RATE_LIMIT_ENABLED=false)
const BASE = process.argv[2] || 'http://127.0.0.1:8080'
const urls = ['/api/items?size=20', '/api/items?keyword=gi%C3%A1o%20tr%C3%ACnh&size=20', '/api/items/57', '/api/items/57/comments', '/api/categories']
const times = []; let errors = 0; const end = Date.now() + 40000; const slow = []
async function loop() {
  while (Date.now() < end) {
    const u = urls[Math.floor(Math.random() * urls.length)]; const t = performance.now()
    try { const r = await fetch(BASE + u); await r.arrayBuffer(); if (!r.ok) errors++ } catch { errors++ }
    const d = performance.now() - t; times.push(d); if (d > 500) slow.push([new Date().toISOString().slice(11, 19), u, Math.round(d)])
    await new Promise((r) => setTimeout(r, 200 + Math.random() * 300))
  }
}
await Promise.all(Array.from({ length: 50 }, loop))
times.sort((a, b) => a - b); const p = (q) => Math.round(times[Math.floor(times.length * q)])
console.log(`requests ${times.length} errors ${errors} rps ${(times.length / 40).toFixed(1)} p50 ${p(0.5)}ms p95 ${p(0.95)}ms p99 ${p(0.99)}ms max ${Math.round(times[times.length - 1])}ms`)
console.log('slow (>500ms):', slow.length, JSON.stringify(slow.slice(0, 12)))
