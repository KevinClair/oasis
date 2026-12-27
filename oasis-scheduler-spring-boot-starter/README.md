# oasis-scheduler-spring-boot-starter

Spring Boot Starter for Oasis scheduler executor clients.

## Core features
- Node register / heartbeat
- Built-in Netty HTTP invoke endpoint
- Handler registry (interface-based)
- Result/log callbacks
- Real-time incremental log streaming
- Graceful shutdown of worker pool

## Basic config
```yaml
oasis:
  scheduler:
    enabled: true
    app-code: order-service
    app-key: your-app-key
    admin:
      base-url: http://127.0.0.1:8080
    server:
      port: 19091
      context-path: /oasis-executor
      verify-invoke-signature: true
    runtime:
      executor-log-buffer-size: 1000
      executor-log-flush-interval-ms: 5000
      executor-log-flush-batch: 100
```

## Real-time log streaming
Handler logs written through `OasisJobContext.log(...)` are stored in a bounded ring buffer and
flushed to admin `/executor/log-stream` every `executor-log-flush-batch` lines or
`executor-log-flush-interval-ms` milliseconds. Each batch carries `fireLogId` and a `seqNo`
range so admin can idempotently upsert into `job_log_chunk`. A final flush runs before the
result callback. When the buffer is full, the oldest entries are overwritten to bound memory.
