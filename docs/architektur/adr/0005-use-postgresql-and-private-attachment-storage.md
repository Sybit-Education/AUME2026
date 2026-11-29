# ADR-0005: Use PostgreSQL and private attachment storage

- Status: Proposed
- Created: 2026-10-29
- Decision owner: Integrationsteam
- Reviewers: Affected Lead Developers; responsible PO and Seezeit-IT as applicable
- Accepted by / date: Pending
- Supersedes: None
- Superseded by: None

## Context

Inspections, resident memberships and follow-ups require structured relationships. Photos and reports need controlled access.

## Decision

Use PostgreSQL for domain records and a private filesystem volume for attachments. Access attachments only through authorization-checked backend endpoints. Store metadata and opaque storage identifiers in PostgreSQL. Use a storage abstraction for later object storage.

## Alternatives considered

Public file serving risks bypassing authorization. Database blobs simplify atomicity but enlarge database backups.

## Consequences

Database and file backups require consistency. Attachment creation/deletion needs staging, retry and orphan cleanup; database and filesystem changes are not one transaction.

## Validation and revisit triggers

Test unauthorized attachment retrieval, upload limits and restoration of a matching database/file backup set.

## Basis and related records

Basis: [Sprint 0 artifact](../../anforderungen/fachlich/Artefakte_UserTeam_Sprint0.md), [quality scenarios](../../anforderungen/qualitaet/qualitaetszenarien-definition-of-ready-done.md) and [architecture overview](../Seezeit-Architektur.md). This record is a proposal, not evidence of implementation or approval.

See the [decision index](README.md) for related decisions.

## Implementation note — attachment storage

The implementation on the attachment-storage branch introduces `AttachmentStorage`: `dev` keeps the private filesystem at `devdata/uploads`; `prod` uses a private SeaweedFS bucket from `compose.prod.yaml`. Metadata and opaque UUID keys remain in PostgreSQL. Existing ownership, inspection-assignment and notification visibility checks run before storage access. No public object URLs are returned.

The local prod-stack check and migration/backup considerations are documented in [deployment](../../deployment.md#private-anhangsablage). Compose pulls a pinned SeaweedFS image and exposes only its S3 API to the backend through an internal proxy. The ADR remains Proposed.
