# 3. Koin for dependency injection

Date: 2026-11-30

## Status

Accepted

## Context

The first sketch used Hilt. Hilt needs an annotation processor, and Glance widgets and WorkManager workers need hand-written entry points. The original note of this decision had no date and asked for a Koin `verify()` test. That test was never added.

## Decision

Use Koin. Wiring lives in Koin modules. Dependency injection does not use KSP. Room still uses KSP, in `core:data` only.

`KoinGraphSmokeTest` starts the real graph and resolves the singletons and ViewModels the app wires. ML Kit and the Gemini bridge are substituted there, because they need Play services. There is no `verify()` test. A missing binding shows up when that smoke test, or the app, asks for it.

## Consequences

- Builds do not run an annotation processor for dependency injection.
- Glance widgets and WorkManager workers take dependencies like any other class.
- A wrong binding fails at runtime, or in the smoke test, rather than at compile time.
