# erupt-ai

**LLM and MCP unified access layer — the foundational AI building block for the Erupt ecosystem.**

Powered by [LangChain4j](https://github.com/langchain4j/langchain4j).

## What this module provides

- **Multi-provider LLM access** — 17 built-in adapters: OpenAI / ChatGPT, Anthropic Claude, Google Gemini, Ollama (local), DeepSeek, Qwen, GLM, Doubao, Grok, Mimo, MiniMax, Mistral, Moonshot, OpenRouter, Together, Fireworks.
- **MCP (Model Context Protocol)** client + server wiring for tool-calling workflows.
- **A2A (agent-to-agent)** protocol support.
- **Chat / Agent / MCP REST endpoints**, exposed as Erupt-managed admin entries — no extra controller code needed.
- **LLM role management & memory tools** for conversational state.

## When to use this module

Add `erupt-ai` when you need:

- A unified API to call any major LLM provider from your Erupt app
- MCP / A2A wiring without writing protocol code yourself
- A foundation to build your **own** agent on top of

## Resumable SSE Redis event store (`erupt.ai.stream-store=redis`)

When resumable SSE streams are backed by Redis Streams, every key uses a shared
`{resume}` hash tag (`<prefix>:{resume}:meta:<generationId>`, `...:stream:<generationId>`,
`...:index`, `...:stats`, `...:active`, `...:active:owners`, `...:stop:<chatId>`).
This is required because the atomic Lua scripts touch multiple keys, including global
index/stats/active keys and eviction candidates; Redis Cluster rejects multi-key commands
across slots with `CROSSSLOT`. Any `{` / `}` in `erupt.ai.redis-key-prefix` are stripped so
the shared tag remains the only hash tag.

**Single-slot trade-off and scale boundary**: all keys hash to one slot, so the global
`index`, `stats`, `active` and `active:owners` keys are a single-slot hotspot and this
backend cannot horizontally scale the event cache across Redis Cluster shards. It targets
one Redis shard (or a cluster whose workload fits in a single slot) with bounded
`eventCacheTtl` and `maxCachedGenerations` / `maxCachedEvents` / `maxCachedBytes` caps.
For very high generation throughput across many nodes, partition by application or use a
dedicated Redis instance rather than assuming Cluster sharding of this cache.

Reconnect with a cursor older than the retained stream tail (e.g. after `MAXLEN` trimming)
returns HTTP 404, matching an expired generation, so clients reset instead of silently
skipping events.

## Looking for a turn-key admin agent?

See **[`erupt-ai-claw`](../erupt-ai-claw)** — it builds on `erupt-ai` and ships a preconfigured agent ("Claw") with tools for natural-language CRUD against your Erupt models, runtime inspection, shell execution and skill invocation. If you want an out-of-the-box assistant rather than raw plumbing, start there.
