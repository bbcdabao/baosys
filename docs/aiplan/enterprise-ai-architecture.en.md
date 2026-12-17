# Enterprise AI Assistant "Dual-Core Decoupled" Architecture Design

[简体中文](enterprise-ai-architecture.md) | **English**

## 1. Overview & Core Value

As internal enterprise microservices and data lakes continue to expand, the traditional model of building large numbers of frontend CRUD forms to organize business operations faces mounting bottlenecks: high development cost, fragmented cross-system workflows, and slow turnaround for long-tail requirements.

This design proposes an enterprise AI assistant architecture based on **"Business Execution Layer (Hands & Feet) × Enterprise Model Brain Layer (Cognition)" dual-core decoupling**:

* **Business Execution Layer (Business & Microservices):** Uses a Global AI Assistant as the unified entry point with an **LUI + GUI hybrid interaction model** (conversation + reusable auxiliary input widgets), backed by an **AI Workflow Middleware** that deterministically orchestrates enterprise RESTful APIs and data lake capabilities.
* **Enterprise Model Brain Layer (Knowledge & Reasoning):** Encapsulates **RAG (enterprise knowledge base) + LLM** behind a standardized **Enterprise LLM Gateway (Unified AI Key)**, insulating upstream business workflows from underlying model and knowledge-base evolution.

This architecture moves beyond early "plain chatbox" prototypes and unconstrained, unpredictable autonomous agents, directly addressing enterprise requirements for **determinism, low error tolerance, strict security, and long-term evolvability**.

---

## 2. Overall Architecture Blueprint

> Ensure that `enterprise-ai-dual-core-architecture.en.svg` sits in the same directory as this document for lossless vector viewing in any Markdown viewer.

![Enterprise AI Assistant Dual-Core Decoupled Architecture Blueprint](./enterprise-ai-dual-core-architecture.en.svg)

---

## 3. Module 1: Business Execution Layer (Hands & Feet)

The Business Execution Layer handles employee interaction, orchestrates deterministic business workflows, and securely invokes backend microservices.

### 3.1 Global AI Assistant & Hybrid Interaction (LUI + GUI)
* **Silent Page Context Injection:** When invoked from any subsystem, the Global AI Assistant automatically attaches current route and entity state (e.g., `{ module: "CRM", entityId: "ORD-202612" }`), eliminating repetitive user input.
* **Reusable Auxiliary Widgets (GenUI):** Voice (ASR) and plain text are inefficient and error-prone for exact entities (people, order IDs, date ranges, permission trees) and sensitive inputs. Rendering inline interactive widgets inside the chat stream establishes a **"voice rough-fill + widget precision-edit"** workflow.
* **Sensitive Data "Bypass Direct-Transfer" Mechanism (Security Red Line):**
  * When a workflow requires passwords, OTPs, secrets, or bank numbers (e.g., creating an enterprise account), the workflow pauses and renders a **Secure Password Widget**.
  * User input is transmitted **directly via a bypass channel** from the frontend to the workflow vault or authentication service—**never sent to the LLM** and never written to plain-text chat logs. Only a masked state notification (e.g., `[System: password securely captured]`) is surfaced to the conversation context.

### 3.2 AI Workflow Middleware (Deterministic Orchestration Engine)
* **Two-Tier Intent Routing Gateway:** As workflows scale to dozens or hundreds, first narrow candidates using frontend context or slash shortcuts (e.g., `/expense`), then dispatch via a lightweight routing model to reduce time-to-first-token and token overhead.
* **Identity Passthrough (OBO, On-Behalf-Of):** Never invoke downstream APIs with a shared "super-admin token." Workflows must pass through the signed-in employee's JWT so existing RBAC and row-level permissions in backend microservices remain strictly enforced.
* **Human-in-the-Loop (HITL) Confirmation for Write Operations:** Read-only queries may run automatically; any write, approval, deletion, or dispatch action must pause and present a **Confirmation Preview Card** in chat before executing.

### 3.3 RESTful API Encapsulation & the Boundary of Replacing Forms
* **Atomic Capability Gateway (MCP / OpenAPI Specification):** Introduce a semantic abstraction layer between fragmented microservices and the workflow middleware to enrich terse field names and enum codes with clear business descriptions.
* **Golden Boundary for Replacing Traditional Forms:**
  * **Best Candidates to Replace:** Multi-microservice chained tasks (employee onboarding, cross-department provisioning), low-frequency long-tail admin pages, and complex ad-hoc data queries.
  * **Keep Traditional Forms:** Ultra-high-frequency, high-density batch entry (e.g., accounting entry of 500 vouchers/day or continuous warehouse barcode scanning), where spreadsheets and keyboard shortcuts remain faster.

---

## 4. Module 2: Enterprise Model Brain Layer (Cognition)

The Enterprise Model Brain Layer applies the **Facade Pattern**, unifying `RAG + LLM` behind a single Enterprise LLM API (Unified AI Key) to completely decouple business workflows from underlying AI infrastructure.

### 4.1 Three Engineering Specifications for the Unified Enterprise LLM Gateway

To prevent the "Unified AI Key" from becoming an undebuggable black box, the gateway contract must enforce three rules:

| Specification | Engineering Requirement | Pain Point Solved |
| :--- | :--- | :--- |
| **RAG Routing Switch** | Differentiate capabilities via the `model` field, e.g., `corp-brain-rag` (knowledge-grounded) vs. `corp-base-llm` (pure reasoning). | Prevents irrelevant knowledge-base snippets from polluting pure extraction/formatting steps while reducing latency. |
| **User Identity Passthrough** | In addition to the system-level AI Key, HTTP headers must pass `X-User-Id` or `X-User-Role`. | Enables permission-aware metadata filtering before vector search, preventing unauthorized exposure of executive or finance documents. |
| **Structured Output & Citations** | Remain fully OpenAI-compatible, enforce `JSON Mode`, and include **retrieval citations (source documents and similarity scores)**. | Guarantees reliable JSON parsing for downstream APIs and makes it easy to diagnose whether an error came from retrieval or reasoning. |

### 4.2 Clear Boundary Between RAG and Fine-Tuning
* **Enterprise Knowledge Must Remain RAG-First:** Policies, approval thresholds, and pricing change frequently and require strict access control. RAG delivers second-level updates and permission filtering, making it the only reliable source for enterprise facts.
* **Use Fine-Tuning (LoRA / SFT) Strictly for "Skills & Formatting":** Never bake volatile business facts into model weights (high cost, slow refresh, stale-fact hallucinations, no per-user ACLs). Limit fine-tuning to internal jargon comprehension and reliable structured JSON generation.

---

## 5. End-to-End Business Loop Example: Creating an Enterprise Account via Chat

Using "a manager creates a system account for a new employee through the AI assistant" to illustrate end-to-end collaboration across both cores and security widgets:

1. **Intent Trigger:** The manager speaks into the Global Assistant: *"Create a staging account for our new contractor Zhang San."*
2. **Brain Guides Business (RAG + LLM):** The AI middleware calls the Enterprise Brain using the **Unified AI Key** (`corp-brain-rag`) with the manager's identity header. The brain retrieves the *IT Account Security Policy*, extracts the rule (*"contractor accounts default to a 30-day validity period and require a strong initial password"*), and returns structured JSON parameters.
3. **Workflow Suspension & Widget Input:** Detecting a missing password and a write operation, the middleware suspends execution and pushes a **Secure Password Widget** plus a **Confirmation Preview Card** (pre-filled with `name=Zhang San`, `type=Contractor`, `validity=30 days`).
4. **Bypass Transfer & Execution:** The manager reviews the summary, enters the initial password, and confirms. The password goes **directly via the encrypted bypass channel** to the auth service while the workflow resumes, passing through the manager's JWT to invoke HR and Identity RESTful APIs sequentially and reporting the outcome in chat.

---

## 6. Phased Evolution & Rollout Recommendations

* **Phase 1 (Foundation & Pilot):** Establish the unified OpenAI-compatible LLM gateway (with permission-filtered RAG) and validate the **"Global Assistant + Deterministic Workflow + Reusable Widgets"** loop on 2–3 high-value cross-system pain points (read-only lookup, IT account & permission provisioning).
* **Phase 2 (Capability Standardization):** Build the Atomic Capability Gateway to semantically wrap core microservice RESTful APIs by domain; expand the shared widget library (password, people/permission picker, date range, approval card, table/chart card).
* **Phase 3 (Self-Service Empowerment):** Open the AI Workflow Middleware to business process administrators so they can visually compose and ship long-tail workflows—realizing **"AI workflows replacing repetitive CRUD form development."**
