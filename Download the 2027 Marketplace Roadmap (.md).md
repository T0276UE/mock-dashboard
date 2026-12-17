# Connected Vehicle Marketplace
## 2027 Product Roadmap

**Status:** Draft for Business Review  
**Planning Period:** January–December 2027  
**Release Cadence:** Quarterly  
**Initial MVP Target:** December 2026  
**Audience:** Business Stakeholders, Product Management, and Engineering Leadership

---

## 1. Executive Summary

The Connected Vehicle Marketplace is a centralized platform designed to simplify the administration, discovery, and management of connected vehicle products, services, and data.

The platform will provide a unified interface for interacting with existing ICS capabilities while improving visibility into customer relationships, vehicle inventories, product activity, and connected vehicle data.

The 2027 roadmap establishes four phases of development, progressing from foundational Marketplace functionality to expanded operational visibility, data governance, and potential fleet and telemetry capabilities.

An initial Minimum Viable Product (MVP) is targeted for completion by December 2026, establishing the core administrative functionality necessary to support continued development throughout 2027.

This roadmap serves as a strategic planning reference, not a definitive technical specification or committed delivery schedule. Scope, sequencing, and timelines remain subject to refinement based on business priorities, integration dependencies, and feasibility.

---

## 2. Roadmap at a Glance

The Marketplace will evolve through four quarterly phases. The December 2026 MVP precedes the January 2027 internal foundation-completion milestone; neither should be interpreted as a customer-facing release commitment.

```mermaid
timeline
    title Connected Vehicle Marketplace | 2026–2027 Roadmap
    Dec 2026 : Internal MVP demonstration
             : Customer, user and permission management
             : ICS administrative endpoints
    Q1 2027 : Marketplace foundation
            : January internal completion milestone
            : FRS targeted; Vehicle Profile tentative
    Q2 2027 : Customer and vehicle visibility
            : Inventory, consent and active products
            : Product addition requests
    Q3 2027 : Data governance and discovery
            : Collibra and data dictionaries
            : Vehicle behavior definitions
    Q4 2027 : Expansion opportunities
            : Fleet Marketplace foundation (candidate)
            : Telemetry on Demand integration (candidate)
```

**Strategic progression:** Foundation → Operational Visibility → Data Discovery → Expansion Opportunities.

> **Diagram note:** The Mermaid block is editable source code. In Confluence, use a Mermaid-capable macro or plugin to render it; otherwise retain the code in a code block or export the rendered diagram as an image.

---

## 3. Initial MVP Milestone
### December 2026 | Core Marketplace Administration

### Objective

Establish and demonstrate foundational Marketplace functionality for customer administration, user management, and permission-based access control. The MVP prioritizes essential administrative workflows and integration with existing ICS administrative endpoints.

### Planned Functionality

**Customer Management.** Provide basic customer visibility and administrative capabilities, allowing authorized users to access and manage customer information within their permitted scope.

**User & Role Management.** Introduce foundational user administration, including the ability to view users, manage supported organizational relationships, and configure administrative access.

**Permissions Management.** Establish permission-based controls that determine which Marketplace capabilities users may access and which operations they may perform. Roles may be used to communicate business-facing access categories without replacing granular authorization.

**ICS Administrative Integration.** Connect Marketplace administrative workflows to existing ICS administrative endpoints.

**End-to-End Platform Integration.** Demonstrate communication among the frontend, backend services, database, and permissions framework.

### Expected Outcome

A functional internal MVP demonstrating basic customer, user, and permissions management supported by ICS administrative services.

**Milestone:** Internal MVP demonstration targeted for December 2026.

---

## 4. Phase 1: Marketplace Foundation
### Q1 2027 | Platform Stabilization & ICS Integration

### Business Objective

Finalize the foundational Marketplace platform and expand integration with existing ICS services. Building upon the December 2026 MVP, this phase focuses on completing remaining development, refining administrative workflows, and preparing the platform for broader operational capabilities.

The primary foundation-completion milestone is targeted for **January 2027**. It is an **internal milestone**, not a customer-facing release.

### Key Initiatives

**Platform Foundation Completion.** Finalize outstanding MVP functionality and improvements identified during development and testing, including customer, user, and permission management workflows.

**FRS Integration.** Target integration of relevant FRS functionality into the Marketplace, subject to service readiness.

**Vehicle Profile Integration.** Evaluate potential integration of Vehicle Profile capabilities to provide additional vehicle-related information and services. This remains tentative.

**Integration Validation.** Validate interoperability between Marketplace components and connected ICS services to support consistent foundational workflows.

### Expected Business Outcomes

A stable foundation for future development, consolidated administrative workflows, and additional ICS integrations where feasible. The platform should be positioned to support customer, vehicle, and product visibility in later phases.

### Key Milestone

**Marketplace Foundation Completion | January 2027.** Remaining foundational changes and validation of core functionality are targeted for completion in January; integration refinement may continue through Q1.

---

## 5. Phase 2: Customer & Vehicle Visibility
### Q2 2027 | Operational Transparency & Product Access

### Business Objective

Expand the Marketplace to provide centralized visibility into customer organizations, vehicle inventories, and connected vehicle product relationships. The emphasis is operational transparency, with limited interaction capabilities such as product addition requests.

### Key Initiatives

**Organizational Structures & User Groups.** Support user groups and sub-organizations to represent customer relationships, user responsibilities, and organizational access boundaries.

**Vehicle Inventory Visibility.** Provide centralized views of vehicles associated with authorized customers.

**Consent & Product Status Visibility.** Surface available consent information and active product or service status for customers and vehicles.

**Customer-to-Product Relationships.** Show existing product assignments and help users identify opportunities for additional service access.

**Product Addition Requests.** Allow authorized users to identify eligible customers or vehicles, select supported products, and submit requests for additional services. Confirmation and request-status visibility may be provided where supported by ICS integrations. This phase prioritizes request initiation rather than unrestricted activation or full lifecycle management.

### Expected Business Outcomes

- Improved visibility into connected vehicle operations.
- Reduced reliance on separate systems for customer and vehicle information.
- Greater transparency into consent and product activity.
- A consistent channel for requesting additional products.
- Better support for organizational access structures.

### Key Milestone

**Customer & Vehicle Visibility Release | Q2 2027.** Users can navigate authorized customer and vehicle inventories, review product and consent information, and initiate supported product addition requests.

---

## 6. Phase 3: Data Governance & Discovery
### Q3 2027 | Data Transparency & Discoverability

### Business Objective

Expand the Marketplace into a centralized discovery interface for connected vehicle data definitions, business terminology, and governance information. The emphasis is accessibility and interpretation of existing governance resources.

### Key Initiatives

**Collibra Integration.** Expose relevant data catalog and governance information through the Marketplace, initially emphasizing discovery over new governance administration workflows.

**Data Dictionary Access.** Provide centralized access to business and technical definitions for supported connected vehicle data elements.

**Vehicle Behavior Definitions.** Surface standardized definitions for vehicle behaviors, events, and related data concepts.

**Governance Metadata.** Make available relevant ownership, classification, and other governance attributes, depending on source-system coverage and maturity.

### Expected Business Outcomes

- Easier discovery of data assets and definitions.
- More consistent interpretation of vehicle-related information.
- Greater transparency into ownership and classification.
- A stronger foundation for analytics and data-driven services.

### Key Milestone

**Data Governance & Discovery Release | Q3 2027.** Users can discover relevant data definitions, vehicle behavior information, and governance metadata through a centralized interface.

---

## 7. Phase 4: Marketplace Expansion Opportunities
### Q4 2027 | Fleet Marketplace & Telemetry on Demand

### Business Objective

Explore two complementary directions for Marketplace expansion: a dedicated **Fleet Marketplace** experience for high-volume vehicle operations, and **Telemetry on Demand (TOD)** integration for monitoring and understanding connected vehicle telemetry. These are **candidate workstreams**, not equally fixed commitments. Q4 scope should be shaped by discovery, integration readiness, stakeholder demand, and capacity.

Fleet functionality would primarily serve dealerships, rental agencies, and other fleet operators. TOD would serve both external customers and internal users, with **internal users as the initial primary audience** for telemetry insights and product refinement.

### Candidate A: Fleet Marketplace Foundation

The Fleet Marketplace would operate as a largely standalone business experience built upon shared Marketplace infrastructure. Its workflows would be oriented around groups of vehicles rather than primarily individual vehicle operations.

**Dedicated Fleet Experience.** Establish fleet-specific navigation and workflows, potentially in a separate view or subdomain.

**Fleet Organization Management.** Adapt customer and organizational structures for dealerships, rental agencies, and other fleet operators.

**Bulk Vehicle Operations.** Explore fleet inventory views, bulk selection, assignment changes, and other high-volume vehicle workflows.

**Product & Data Lifecycles.** Evaluate fleet-level product addition, activation, deactivation, and data operations, subject to supported ICS capabilities.

**Business Logic Adaptation.** Review, extend, and version existing customer, vehicle, product, and permission logic so fleet-specific operations do not disrupt the Core Marketplace.

Given the likely breadth of this work, a reasonable Q4 outcome is an **initial fleet foundation or validated pilot**, not a comprehensive fleet management product.

### Candidate B: Telemetry on Demand (TOD) Integration

TOD integration would expand the Marketplace from managing relationships and service status toward **observing how connected vehicle products and data behave over time**.

The intended insight model centers on tracked **VIN–product–customer associations**, allowing users to understand telemetry in the context of the vehicle, the associated product or service, and the relevant customer relationship.

**Live Telemetry Monitoring.** Explore near-real-time visibility into supported telemetry streams and product-related signals, subject to availability, access, and performance constraints.

**Historical Monitoring.** Provide access to available historical telemetry for trend analysis, troubleshooting, and comparison over time.

**Association-Aware Insights.** Contextualize observations by VIN, product, and customer to make data more actionable and traceable.

**Product Creation & Refinement.** Use telemetry insights to inform new product concepts, assess existing product behavior, identify gaps, and support iterative improvement. The precise workflows for product creation remain to be defined.

**Internal and Customer Use Cases.** Initially emphasize internal operational, product, and engineering insight needs while evaluating which customer-facing views and controls provide value.

Potential future opportunities include diagnostics, adoption and usage insights, anomaly detection, service quality monitoring, and fleet-level telemetry analysis. These are exploration areas rather than Q4 commitments.

### Shared Platform and Distinct Experiences

The Core Marketplace, prospective Fleet Marketplace, and TOD insight capabilities should reuse identity, permissions, customer and vehicle associations, and service integration foundations wherever practical. Fleet would have a distinct business experience; TOD may be exposed through shared insight services and tailored views for different audiences.

```mermaid
flowchart TB
    P[Connected Vehicle Marketplace Platform]
    P --> C[Core Marketplace]
    P --> F[Fleet Marketplace<br/>Candidate standalone experience]
    P --> T[TOD Insights<br/>Candidate integration]
    C --> CC[Customer, vehicle and product visibility]
    F --> FF[Bulk fleet operations<br/>Fleet-specific lifecycle rules]
    T --> TT[Live and historical telemetry<br/>VIN-product-customer context]
    C -. uses .-> S[Shared identity, permissions,<br/>associations and ICS integrations]
    F -. uses .-> S
    T -. uses .-> S
    classDef core fill:#e7eef8,stroke:#37618f,color:#183553;
    classDef candidate fill:#eaf5f1,stroke:#397e70,color:#174d42;
    classDef shared fill:#f2f3f5,stroke:#6c7480,color:#252a32;
    class C,CC core;
    class F,FF,T,TT candidate;
    class S shared;
```

### Prioritization and Potential Q4 Milestones

Rather than committing to two full expansion programs in one quarter, Q4 planning should evaluate:

1. **Business value and audience readiness:** Fleet operator demand versus immediate internal TOD insight use cases.
2. **Integration feasibility:** Availability of fleet workflows, TOD telemetry, historical data, and association data.
3. **Shared prerequisites:** Permissions, VIN–product–customer mappings, data quality, and service contracts.
4. **Delivery capacity:** Whether to prioritize one workstream, run limited pilots of both, or sequence one into 2028.

**Candidate Q4 outcome:** A validated expansion foundation with one or more demonstrable fleet or TOD workflows, and a business-backed plan for further rollout. Final scope should be agreed during Q4 planning.

---

## 8. Strategic Development Principles

**Incremental Delivery.** Each quarterly phase should introduce meaningful business value while building on previous functionality.

**Business-Driven Prioritization.** Stakeholder needs, operational value, feasibility, and capacity should determine priorities.

**Shared Platform Architecture.** Reuse foundational Marketplace infrastructure without forcing distinct business experiences into identical workflows.

**Integration Readiness.** External ICS services, governance systems, and telemetry data availability may influence timing.

**Security & Access Management.** Maintain appropriate access controls and customer-scoped visibility, especially for telemetry and fleet-wide operations.

**Scalability & Extensibility.** Account for increasing customer relationships, vehicle volumes, service integrations, and new business domains.

---

## 9. Roadmap Governance & Flexibility

This roadmap supports strategic planning, stakeholder alignment, and future engineering discussions. It does not establish final implementation requirements or guarantee delivery of every proposed capability.

**Scope labels:**
- **MVP:** Essential functionality for the initial internal demonstration.
- **Planned:** Currently included in a quarterly development roadmap.
- **Targeted:** Intended, subject to feasibility and dependencies.
- **Tentative / Candidate:** Under evaluation; requires further prioritization or discovery.

Roadmap scope should be reviewed quarterly to assess progress, integration readiness, technical feasibility, stakeholder feedback, and potential changes in priorities. In particular, Phase 4 Fleet and TOD opportunities should be compared before committing to a delivery package.

---

## 10. Beyond 2027: Future Opportunities

Potential future areas include Vehicles on Demand, Smart Data Streaming, expanded fleet operations, analytics and reporting, additional ICS integrations, and product lifecycle automation. Further TOD capabilities may include fleet-level analytics, telemetry-driven diagnostics, and broader customer-facing insight experiences.

These opportunities are not committed 2027 deliverables and require future business evaluation.

---

**Document Maintenance:** Working Draft | Quarterly Review | Business Planning and Strategic Alignment

*The diagrams above are Mermaid source blocks, intentionally editable for Confluence or other Markdown-compatible tooling.*
