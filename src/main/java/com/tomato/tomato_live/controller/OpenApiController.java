package com.tomato.tomato_live.controller;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves a self-contained OpenAPI 3.1.0 specification and minimal interactive viewer at /docs
 * without third-party UI libraries that conflict with Spring Boot 4.2.1.
 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class OpenApiController {

    private static final String OPENAPI_JSON = """
            {
              "openapi": "3.1.0",
              "info": {
                "title": "Tomato Live API",
                "version": "1.0.0",
                "description": "Asynchronous order dispatch, live SSE tracking, HMAC-verified payments, catalog, and grounded AI support."
              },
              "servers": [{ "url": "/" }],
              "components": {
                "securitySchemes": {
                  "bearerAuth": {
                    "type": "http",
                    "scheme": "bearer",
                    "bearerFormat": "JWT"
                  }
                }
              },
              "paths": {
                "/actuator/health": {
                  "get": { "summary": "Service health check", "tags": ["System"], "responses": { "200": { "description": "Healthy" } } }
                },
                "/api/auth/register": {
                  "post": { "summary": "Register CUSTOMER account", "tags": ["Auth"], "responses": { "201": { "description": "Created" }, "409": { "description": "Duplicate email" } } }
                },
                "/api/auth/login": {
                  "post": { "summary": "Authenticate and issue JWT", "tags": ["Auth"], "responses": { "200": { "description": "OK" }, "401": { "description": "Invalid credentials" } } }
                },
                "/api/auth/me": {
                  "get": { "summary": "Current user profile", "tags": ["Auth"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "401": { "description": "Unauthorized" } } }
                },
                "/api/restaurants": {
                  "get": { "summary": "List open restaurants", "tags": ["Catalog"], "responses": { "200": { "description": "OK" } } },
                  "post": { "summary": "Create restaurant (RESTAURANT/ADMIN)", "tags": ["Catalog"], "security": [{ "bearerAuth": [] }], "responses": { "201": { "description": "Created" } } }
                },
                "/api/restaurants/{id}": {
                  "get": { "summary": "Get restaurant by ID", "tags": ["Catalog"], "responses": { "200": { "description": "OK" }, "404": { "description": "Not found" } } }
                },
                "/api/restaurants/{id}/menu": {
                  "get": { "summary": "List menu items for restaurant", "tags": ["Catalog"], "responses": { "200": { "description": "OK" } } },
                  "post": { "summary": "Add menu item (owner RESTAURANT/ADMIN)", "tags": ["Catalog"], "security": [{ "bearerAuth": [] }], "responses": { "201": { "description": "Created" } } }
                },
                "/api/orders": {
                  "get": { "summary": "Role-scoped order list", "tags": ["Orders"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" } } },
                  "post": { "summary": "Create order with Idempotency-Key (CUSTOMER)", "tags": ["Orders"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "403": { "description": "Forbidden" }, "409": { "description": "Idempotency conflict" } } }
                },
                "/api/orders/{id}": {
                  "get": { "summary": "Get order (returns id, status, total and metadata)", "tags": ["Orders"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "403": { "description": "Forbidden" } } }
                },
                "/api/orders/{id}/status": {
                  "post": { "summary": "Transition order status (role & state-machine checked)", "tags": ["Orders"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "403": { "description": "Forbidden" }, "409": { "description": "Invalid transition or optimistic lock conflict" } } }
                },
                "/api/orders/{id}/tracking": {
                  "get": { "summary": "Order tracking snapshot with ETA", "tags": ["Tracking"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" } } }
                },
                "/api/orders/{id}/track": {
                  "get": { "summary": "Authenticated SSE tracking stream", "tags": ["Tracking"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "text/event-stream" } } }
                },
                "/api/riders/{id}/location": {
                  "post": { "summary": "Update rider GPS location and optional availability", "tags": ["Riders"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "503": { "description": "Redis unavailable" } } }
                },
                "/api/riders/{id}/offers": {
                  "get": { "summary": "List pending dispatch offers for rider", "tags": ["Riders"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" } } }
                },
                "/api/riders/{id}/offers/{offerId}/accept": {
                  "post": { "summary": "Accept pending dispatch offer", "tags": ["Riders"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "409": { "description": "Expired, already assigned, or at capacity" } } }
                },
                "/api/riders/{id}/offers/{offerId}/reject": {
                  "post": { "summary": "Reject pending dispatch offer", "tags": ["Riders"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" } } }
                },
                "/api/payments": {
                  "post": { "summary": "Create idempotent mock payment intent (CUSTOMER)", "tags": ["Payments"], "security": [{ "bearerAuth": [] }], "responses": { "201": { "description": "Created" }, "409": { "description": "Active payment exists" } } }
                },
                "/api/payments/{id}": {
                  "get": { "summary": "Get payment by ID", "tags": ["Payments"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" } } }
                },
                "/api/payments/by-order/{orderId}": {
                  "get": { "summary": "Get latest payment for an order", "tags": ["Payments"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "404": { "description": "No payment found" } } }
                },
                "/api/payments/webhook": {
                  "post": { "summary": "HMAC-SHA256 verified payment webhook (supports id/type/data.order_id/data.amount and legacy eventId/eventType/providerReference)", "tags": ["Payments"], "responses": { "200": { "description": "Processed or duplicate" }, "401": { "description": "Invalid signature" } } }
                },
                "/api/support/chat": {
                  "post": { "summary": "Grounded AI customer support chat", "tags": ["Support"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "429": { "description": "Rate limited" }, "503": { "description": "LLM disabled or unavailable" } } }
                },
                "/api/support/ask": {
                  "post": { "summary": "Evaluator-compatible AI support endpoint delegating to SupportService", "tags": ["Support"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" }, "429": { "description": "Rate limited" }, "503": { "description": "LLM disabled or unavailable" } } }
                },
                "/api/admin/metrics": {
                  "get": { "summary": "Operational metrics derived from PostgreSQL/Redis (ADMIN)", "tags": ["Admin"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" } } }
                },
                "/api/admin/dispatch/jobs": {
                  "get": { "summary": "Recent dispatch jobs inspector (ADMIN)", "tags": ["Admin"], "security": [{ "bearerAuth": [] }], "responses": { "200": { "description": "OK" } } }
                },
                "/api/eval/actors": {
                  "post": { "summary": "Seed evaluator actors (only when EVAL_ACTORS_ENABLED=true)", "tags": ["Eval"], "responses": { "201": { "description": "Created" } } }
                }
              }
            }
            """;

    private static final String DOCS_HTML = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>Tomato Live API Docs</title>
              <style>
                body { font-family: Inter, system-ui, -apple-system, sans-serif; margin: 0; background: #fff; color: #090909; }
                header { border-bottom: 1px solid #e5e5e5; padding: 24px 32px; display: flex; justify-content: space-between; align-items: center; }
                h1 { font-size: 20px; margin: 0; letter-spacing: -0.02em; }
                a { color: #090909; text-decoration: underline; font-size: 13px; }
                main { max-width: 960px; margin: 0 auto; padding: 24px 32px 64px; }
                .group { margin-top: 28px; }
                .group h2 { font-size: 13px; text-transform: uppercase; letter-spacing: 0.06em; color: #737373; border-bottom: 1px solid #e5e5e5; padding-bottom: 8px; }
                .op { display: flex; gap: 12px; align-items: baseline; padding: 10px 0; border-bottom: 1px solid #f5f5f5; font-size: 14px; }
                .method { font-family: ui-monospace, SFMono-Regular, monospace; font-size: 11px; font-weight: 700; min-width: 52px; text-transform: uppercase; padding: 2px 6px; border: 1px solid #090909; border-radius: 4px; text-align: center; }
                .path { font-family: ui-monospace, SFMono-Regular, monospace; font-weight: 600; }
                .summary { color: #525252; font-size: 13px; }
              </style>
            </head>
            <body>
              <header>
                <div>
                  <h1>Tomato Live API Documentation</h1>
                  <div style="font-size:13px;color:#737373;margin-top:4px;">OpenAPI 3.1.0</div>
                </div>
                <a href="/api/openapi.json">OpenAPI JSON</a>
              </header>
              <main id="app"><p style="color:#737373;">Loading specification…</p></main>
              <script>
                fetch('/api/openapi.json').then(r => r.json()).then(spec => {
                  const groups = {};
                  for (const [path, methods] of Object.entries(spec.paths)) {
                    for (const [method, info] of Object.entries(methods)) {
                      const tag = (info.tags && info.tags[0]) || 'General';
                      (groups[tag] = groups[tag] || []).push({ method, path, summary: info.summary || '' });
                    }
                  }
                  const main = document.getElementById('app');
                  main.innerHTML = '';
                  for (const [tag, ops] of Object.entries(groups)) {
                    const sec = document.createElement('section');
                    sec.className = 'group';
                    const h = document.createElement('h2');
                    h.textContent = tag;
                    sec.appendChild(h);
                    for (const op of ops) {
                      const row = document.createElement('div');
                      row.className = 'op';
                      row.innerHTML = '<span class="method"></span><span class="path"></span><span class="summary"></span>';
                      row.children[0].textContent = op.method;
                      row.children[1].textContent = op.path;
                      row.children[2].textContent = op.summary;
                      sec.appendChild(row);
                    }
                    main.appendChild(sec);
                  }
                });
              </script>
            </body>
            </html>
            """;

    @GetMapping(value = "/api/openapi.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public String openApiSpec() {
        return OPENAPI_JSON;
    }

    @GetMapping(value = "/docs", produces = MediaType.TEXT_HTML_VALUE)
    public String docsUi() {
        return DOCS_HTML;
    }
}
