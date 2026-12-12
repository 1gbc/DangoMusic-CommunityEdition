# Repository workflow

Use `refactor/shared-mc-adapters` as the development base and pull request target for all supported Minecraft versions, including GTNH 1.7.10.

After completing and verifying an authorized update in this repository, commit only the changes for that task and push the commit to the current branch on the 1gbc/DangoMusic-CommunityEdition GitHub repository. Follow any per-task instructions about review or publishing. Respect branch protection and never force-push. If the push fails, report the reason and the local commit.

For versioning and release work, follow [Versioning and releases](CONTRIBUTING.md#版本号与发布). Keep incremental development versions and their JARs local. Push a development iteration only when the user separately requests source synchronization, and reserve GitHub Releases for approved formal versions.

## GTNH player UI

Use continuous corners for all existing and future DangoMusic player interfaces, menus, artwork masks, and HUD controls wherever a rounded contour is needed. Reuse the project's continuous-corner shapes and shaders. Keep source-specific materials and layouts independent of corner geometry.
