# Obsidian Auto Farmer (Fabric)

一个客户端侧 Fabric Mod，用于自动执行以下循环：

1. 在指定半径内寻找仍有岩浆的坩埚（`LAVA_CAULDRON`）。
2. 使用背包中的空桶装取岩浆。
3. 通过 Baritone 的 `#goto` 命令移动到指定目标位置。
4. 在目标位置放置岩浆。
5. 若目标位置生成黑曜石，则自动切换镐子并持续挖掘直到不再是黑曜石。
6. 回到第 1 步继续循环。

## 使用方式

- 启动循环：

```mcfunction
/obsidianfarmer start <radius> <x> <y> <z>
```

例如：

```mcfunction
/obsidianfarmer start 24 100 64 100
```

- 查看状态：

```mcfunction
/obsidianfarmer status
```

- 停止：

```mcfunction
/obsidianfarmer stop
```

## 依赖与注意事项

- 本 Mod 通过发送聊天消息 `#goto` / `#stop` 使用 Baritone 进行导航。
- 请确保客户端已安装并可用 Baritone。
- 需要背包中有空桶和至少一把镐子。
- 该逻辑基于客户端行为，服务器可能因反作弊或交互限制导致失败。

## CI 自动编译

仓库已包含 GitHub Actions 工作流：

- `.github/workflows/build.yml`

在每次 `push` 和 `pull_request` 时自动执行：

```bash
gradle build --no-daemon
```
