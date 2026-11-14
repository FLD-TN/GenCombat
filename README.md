# GenCombat

Combat tag của GenPvP (Paper 1.21.11, cần GenCore; GenEvents, PlaceholderAPI không bắt buộc). Thay phần combat tag
trong GenCore: có GenCombat thì GenCore hỏi GenCombat mọi câu "đang combat?" (shop, bán, sửa, enchant, vault...).

- `config.yml`: hồ sơ theo world, vùng có sẵn (spawn GenCore, vùng GenEvents), hiển thị, safe zone, thoát game,
  bảo vệ người mới.
- `profiles.yml`: hồ sơ luật (chặn lệnh, teleport, elytra, bay, item, block, menu GenCore, phạt khi thoát),
  kế thừa bằng `extends`.
- `regions.yml`: vùng riêng (`/gencombat region ...`), cờ `no-tag`, `safe-zone`, `tag-on-enter`.
- Lệnh: `/combat`, `/newbie [off]`, `/gencombat tag|untag|info|newbie|region|reload`.
- Placeholder: `%gencombat_in_combat%`, `%gencombat_time%`, `%gencombat_enemy%`, `%gencombat_enemy_health%`,
  `%gencombat_logs%`, `%gencombat_newbie%`, `%gencombat_newbie_on%`.

Build: `./gradlew build` (cần GenCore và GenEvents trong mavenLocal: `./gradlew publishToMavenLocal` ở 2 thư mục đó).
