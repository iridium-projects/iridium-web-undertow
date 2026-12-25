# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project uses **Feature-driven Calendar Versioning** (`YY.RELEASE.PATCH`):

- **Releases are driven by completed features** — no fixed release dates or artificial deadlines.
- **Bugfixes can be released independently** by incrementing `PATCH` (`YY.RELEASE.PATCH`).
- **Breaking changes are documented transparently** under `### Changed` or `### Removed` with a `**BREAKING:**` prefix.
- **The release counter resets each calendar year** (e.g., `27.x.y` → `28.0.0`).

## [Unreleased]

### Added

- Initial `27.0.0` baseline and Feature-driven Calendar Versioning (`YY.RELEASE.PATCH`).

### Changed

- **BREAKING:** Moved all packages and the Maven group from `cc.asylum` to `io.iridium4j` (`cc.asylum.iridium.*` → `io.iridium4j.*`, `cc.asylum.forgery.*` → `io.iridium4j.forgery.*`). Migration: replace `cc.asylum.iridium` with `io.iridium4j` and `cc.asylum` with `io.iridium4j` in imports, dependency coordinates and `META-INF/services` file names.

### Deprecated

### Removed

### Fixed

### Security
