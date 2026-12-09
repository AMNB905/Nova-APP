#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Nova 一起听同步仿真（排查「莫名其妙暂停 / 乱跳」用）

它把三方都建模进来，跑虚拟时间：
  1. 服务端：照 internal/accounts/listen.go 的真实语义实现
     （create / join / state / push / addsong / removesong / reorder / skip，含 player 锚点外推）
  2. 客户端：照 app 的 data/listen/ListenSyncEngine.kt 实现
     （5s tick、adopt、push、跟听开关、房主唯一曲目来源）
  3. 播放器：照 Media3 的真实行为实现
     （prepare 有等待、随时可能 buffering、isPlaying 在缓冲与切歌窗口里是 false、
       playWhenReady 才是「用户的意图」、播到结尾自动接下一首、队尾停住）

判定口径：
  * 用户意图（intent）= playWhenReady，引擎不许把它从 True 改成 False；
  * 房间状态（room.playing）是给人看的，房主是唯一权威；
  * 任何「引擎导致的暂停」都算一次 anomaly，并打印现场。

用法：
  python tools/listen_sim.py                    # 跑默认场景，v1/v2 对比
  python tools/listen_sim.py --logic v1 -v      # 只看老逻辑，打印时间线
  python tools/listen_sim.py --seeds 50         # 多种子统计
"""

from __future__ import annotations

import argparse
import random
from dataclasses import dataclass, field

# ---------------------------------------------------------------- 常量

STEP_MS = 100                 # 仿真步长
POLL_MS = 5_000               # 引擎 tick
DRIFT_MS = 10_000
END_EPSILON_MS = 700
RETRY_BACKOFF_MS = 20_000
PUSH_GAP_MS = 2_500
AUTO_ADVANCE_GAP_MS = 12_000
PREPARE_MS = (300, 1_400)     # 签直链 + prepare
STALL_MS = (200, 2_200)       # 网络抖动导致的 buffering
STALL_PROB_PER_SEC = 0.06     # 每秒卡一次的概率（在线流）


# ---------------------------------------------------------------- 服务端

@dataclass
class Song:
    id: str
    source: str = "tx"
    title: str = ""
    dur: int = 200_000        # 元数据里的时长（可能和真实音频不一致）

    @property
    def key(self) -> str:
        return f"{self.id}|{self.source}"

    def view(self) -> dict:
        return {"id": self.id, "source": self.source, "title": self.title, "durationMs": self.dur}


class Server:
    """照 listen.go 写的房间状态机。"""

    def __init__(self, seed: int = 0):
        self.rooms: dict[str, dict] = {}
        self.rng = random.Random(seed)

    # -- 工具 --
    def _room(self, code):
        return self.rooms.get(code)

    @staticmethod
    def current_song(room) -> Song | None:
        q = room["queue"]
        if not q:
            return None
        return q[min(max(room["queueIndex"], 0), len(q) - 1)]

    @staticmethod
    def projected(room, now: int) -> int:
        if room["playing"]:
            return room["positionMs"] + max(0, now - room["pushedAtMs"])
        return room["positionMs"]

    def snapshot(self, room, now: int) -> dict:
        """客户端拿到的房间快照（等价于 App 解码后的 ListenRoom）。"""
        song = self.current_song(room)
        q = room["queue"]
        return {
            "code": room["code"],
            "hostUid": room["hostUid"],
            "members": list(room["members"]),
            "queue": list(q),
            "queueIndex": min(room["queueIndex"], max(0, len(q) - 1)),
            "song": song,
            "positionMs": room["positionMs"],
            "playing": room["playing"],
            "forceFollow": room["forceFollow"],
            "controllerUid": room["controllerUid"],
            "pushedAtMs": room["pushedAtMs"],
        }

    def view(self, room, now: int) -> dict:
        """线上 JSON 形态，排查时打印用。"""
        snap = self.snapshot(room, now)
        snap["queue"] = [s.view() for s in snap["queue"]]
        snap["song"] = snap["song"].view() if snap["song"] else None
        return snap

    # -- 接口 --
    def create(self, uid: str, name: str, queue: list[Song] | None = None) -> str:
        code = f"R{len(self.rooms) + 1:03d}"
        self.rooms[code] = {
            "code": code, "name": name, "hostUid": uid, "members": [uid],
            "queue": list(queue or []), "queueIndex": 0, "positionMs": 0,
            "playing": False,                      # ← 与 listenCreate 一致：不写 Playing
            "pushedAtMs": 0, "controllerUid": uid, "forceFollow": False,
        }
        return code

    def join(self, code: str, uid: str) -> None:
        room = self._room(code)
        if room and uid not in room["members"]:
            room["members"].append(uid)

    def state(self, code: str, uid: str, now: int):
        room = self._room(code)
        if not room or uid not in room["members"]:
            return None
        return self.snapshot(room, now)

    def push(self, code: str, uid: str, song: Song | None, pos: int, playing: bool,
             has_position: bool = True, now: int = 0) -> None:
        room = self._room(code)
        if not room:
            return
        controller = room["controllerUid"] or room["hostUid"]
        switched = False
        if song is not None:
            q = room["queue"]
            if not q:
                room["queue"] = [song]
                room["queueIndex"] = 0
                room["positionMs"] = pos
                switched = True
            else:
                idx = next((i for i, s in enumerate(q) if s.key == song.key), -1)
                if idx >= 0 and idx != room["queueIndex"]:
                    room["queueIndex"] = idx
                    room["positionMs"] = pos
                    switched = True
                elif idx < 0:
                    q.append(song)
                    room["queueIndex"] = len(q) - 1
                    room["positionMs"] = pos
                    switched = True
        if switched:
            # ← listen.go 在这里只改 Controller/PushedAt，**不动 Playing**
            room["controllerUid"] = uid
            room["pushedAtMs"] = now
        elif uid == controller:
            if has_position:
                room["positionMs"] = max(0, pos)
            room["playing"] = playing
            room["pushedAtMs"] = now

    def add_song(self, code: str, uid: str, song: Song, now: int) -> None:
        room = self._room(code)
        if not room:
            return
        if any(s.key == song.key for s in room["queue"]):
            return
        room["queue"].append(song)
        if len(room["queue"]) == 1:
            room["queueIndex"] = 0         # ← 与 listenAddSong 一致：不写 Playing

    def remove_song(self, code: str, uid: str, index: int, now: int) -> None:
        room = self._room(code)
        if not room or not (0 <= index < len(room["queue"])):
            return
        current = index == room["queueIndex"]
        room["queue"].pop(index)
        if not room["queue"]:
            room["queueIndex"] = 0
            room["positionMs"] = 0
            room["playing"] = False
        elif index < room["queueIndex"]:
            room["queueIndex"] -= 1
        elif current:
            room["queueIndex"] = min(room["queueIndex"], len(room["queue"]) - 1)
            room["positionMs"] = 0
            room["playing"] = True
            room["pushedAtMs"] = now
            room["controllerUid"] = room["hostUid"]

    def reorder(self, code: str, uid: str, keys: list[str]) -> None:
        room = self._room(code)
        if not room or len(keys) != len(room["queue"]):
            return
        by_key = {s.key: s for s in room["queue"]}
        cur = self.current_song(room)
        room["queue"] = [by_key[k] for k in keys if k in by_key]
        if cur:
            room["queueIndex"] = next((i for i, s in enumerate(room["queue"]) if s.key == cur.key), 0)

    def skip(self, code: str, uid: str, index: int, now: int) -> None:
        room = self._room(code)
        if not room or not (0 <= index < len(room["queue"])):
            return
        if index != room["queueIndex"] or not room["playing"]:
            room["queueIndex"] = index
            room["positionMs"] = 0
            room["playing"] = True
            room["pushedAtMs"] = now
        room["controllerUid"] = uid        # ← listenSkip 不校验房主


# ---------------------------------------------------------------- 播放器

class Player:
    """Media3 行为模型：prepare 有等待、会 buffering、intent 与 isPlaying 分离。"""

    def __init__(self, rng: random.Random):
        self.rng = rng
        self.queue: list[Song] = []
        self.index = 0
        self.key: str | None = None
        self.pos = 0
        self.meta_dur = 0
        self.real_dur = 0
        self.intent = False        # playWhenReady
        self.user_intent = False   # 用户自己想不想听（引擎不该改它）
        self.is_playing = False    # MediaController.isPlaying
        self.buffering_until = 0
        self.transitioning = False
        self.is_host = False

    # -- 内部 --
    def _load(self, song: Song, pos: int):
        self.key = song.key
        self.meta_dur = song.dur
        # 真实音频长度常比元数据长一点，短了就会「提前播完」
        self.real_dur = max(5_000, int(song.dur * self.rng.uniform(0.97, 1.06)))
        self.pos = pos

    def _stall(self, now: int):
        self.buffering_until = now + self.rng.randint(*STALL_MS)
        self.is_playing = False

    # -- 对外 --
    def play_context(self, queue: list[Song], index: int, pos: int, now: int, engines: "Stats"):
        self.queue = list(dict((s.key, s) for s in queue).values())
        self.index = max(0, min(index, len(self.queue) - 1))
        self._load(self.queue[self.index], 0)
        self.intent = True
        self.is_playing = False
        self.buffering_until = now + self.rng.randint(*PREPARE_MS)

    def seek(self, pos: int):
        self.pos = max(0, min(pos, self.real_dur))

    def play(self, now: int):
        self.intent = True
        self.is_playing = False
        self.buffering_until = max(self.buffering_until, now + self.rng.randint(150, 600))

    def pause(self, now: int, by: str, stats: "Stats", room_playing: bool):
        if by == "engine":
            if room_playing:
                stats.engine_pauses += 1       # 房间说「播放中」，引擎却把声音停了
                stats.note(f"{now:>7} [{'房主' if self.is_host else '成员'}] 引擎暂停，但房间是播放中")
            if self.is_host and self.user_intent:
                stats.host_pauses += 1         # 房主自己想听，引擎把它按停了（会被推给全房）
                stats.note(f"{now:>7} [房主] 引擎把用户想听的音乐按停了")
        self.intent = False
        self.is_playing = False

    def toggle(self, now: int, by: str, stats: "Stats", room_playing: bool):
        if by == "user":
            self.user_intent = not self.user_intent
        if self.intent:
            self.pause(now, by, stats, room_playing)
        else:
            self.play(now)

    def tick(self, now: int, dt: int):
        if self.key is None:
            return
        if now < self.buffering_until:
            self.is_playing = False
            return
        if not self.intent:
            self.is_playing = False
            return
        # 随机缓冲（在线流的日常）
        if self.is_playing and self.rng.random() < STALL_PROB_PER_SEC * dt / 1000:
            self._stall(now)
            return
        self.is_playing = True
        self.pos += dt
        if self.pos < self.real_dur:
            return
        # 本首放完
        if self.index + 1 < len(self.queue):
            self.index += 1
            self._load(self.queue[self.index], 0)
            self.pos = 0
            self.is_playing = False
            self.buffering_until = now + self.rng.randint(80, 350)
        else:
            # 队尾：ExoPlayer 停在 ENDED，playWhenReady 仍是 true
            self.pos = self.real_dur
            self.is_playing = False

    @property
    def at_queue_end(self) -> bool:
        """ExoPlayer 真的停在队尾（STATE_ENDED）：按真实音频长度算，别拿元数据提前判死。"""
        return (self.key is not None and bool(self.queue)
                and self.index == len(self.queue) - 1
                and not self.is_playing
                and self.pos >= self.real_dur - END_EPSILON_MS)


# ---------------------------------------------------------------- 统计

class Stats:
    def __init__(self, verbose: bool = False):
        self.engine_pauses = 0          # 房间说播放中、引擎却把声音停了
        self.host_pauses = 0            # 房主想听、引擎把它按停了（会被推给全房）
        self.room_pauses = 0            # 房间从 playing 翻成 paused 的次数（非用户操作）
        self.bad_jumps = 0              # 非用户操作导致的换歌
        self.stuck_paused_ms = 0        # 用户想听、却没声音的时长
        self.room_says_paused_ms = 0    # 房间显示暂停、但用户想听的时长
        self.auto_skips = 0             # 引擎自己发起的换歌
        self.ticks = 0
        self.verbose = verbose
        self.lines: list[str] = []

    def note(self, msg: str):
        self.lines.append(msg)
        if self.verbose:
            print(msg)


# ---------------------------------------------------------------- 客户端引擎

class Client:
    def __init__(self, name: str, uid: str, server: Server, rng: random.Random,
                 logic: str, stats: Stats, host: bool = False):
        self.name, self.uid, self.server = name, uid, server
        self.rng = rng
        self.logic = logic          # v1 = 0.7.73 现状；v2 = 修复版
        self.stats = stats
        self.player = Player(rng)
        self.player.is_host = host
        self.code: str | None = None
        self.follow = True
        self.last_adopt_key: str | None = None
        self.last_adopt_at = 0
        self.last_push_at = 0
        self.last_auto_advance_at = 0
        self.last_pushed: tuple | None = None
        self.host = host
        self.online = True

    # -- 工具 --
    def _state_view(self, now: int):
        if not self.online or not self.code:
            return None
        if self.rng.random() < 0.02:      # 2% 拉状态失败（弱网）
            return None
        return self.server.state(self.code, self.uid, now)

    def _projected(self, room, now: int) -> int:
        base = room["positionMs"]
        return base + max(0, now - room["pushedAtMs"]) if room["playing"] else base

    def _target(self, room) -> Song | None:
        q = room["queue"]
        if not q:
            return None
        return q[min(max(room["queueIndex"], 0), len(q) - 1)]

    def _is_host(self, room) -> bool:
        host = room["hostUid"] or (room["members"][0] if room["members"] else "")
        return bool(host) and host == self.uid

    # -- 引擎 --
    def tick(self, now: int):
        room = self._state_view(now)
        if room is None:
            return
        self.stats.ticks += 1
        target = self._target(room)
        if target is None:
            return
        if self.logic == "v1":
            if room["playing"] and target.dur > 0 and \
                    self._projected(room, now) >= target.dur - END_EPSILON_MS:
                if self._is_host(room):
                    self._advance_room(room, now)
                return
        else:
            # v2：只听「本地播放器真的放到头了」，不按服务端外推提前切，避免提前跳/提前停；
            # 但本地队列到头的确要有人往下走（歌是后加的，本地窗口里没有）
            if self._is_host(room) and room["playing"] and self.player.at_queue_end:
                nxt = room["queueIndex"] + 1
                if nxt <= len(room["queue"]) - 1:
                    if now - self.last_auto_advance_at >= AUTO_ADVANCE_GAP_MS:
                        self.last_auto_advance_at = now
                        self.stats.auto_skips += 1
                        self.server.skip(self.code, self.uid, nxt, now)
                        self.stats.note(f"{now:>7} [房主] 本地这首放完，接下一首")
                    return
        effective = self.follow or room["forceFollow"]
        changed = self._adopt(room, target, now) if effective else False
        if not changed:
            self._push(room, target, now)

    def _advance_room(self, room, now: int):
        if now - self.last_auto_advance_at < AUTO_ADVANCE_GAP_MS:
            return
        self.last_auto_advance_at = now
        nxt = room["queueIndex"] + 1
        self.stats.auto_skips += 1
        if nxt <= len(room["queue"]) - 1:
            self.server.skip(self.code, self.uid, nxt, now)
        else:
            self.server.push(self.code, self.uid, None, room["positionMs"], False, now=now)

    def _adopt(self, room, target: Song, now: int) -> bool:
        duration = target.dur if target.dur > 0 else 2 ** 62
        projected = max(0, min(self._projected(room, now), duration))
        local_key = self.player.key

        if room["playing"] and target.dur > 0 and projected >= target.dur - END_EPSILON_MS:
            return False                       # 这首已到末尾：不回拽

        if local_key != target.key:
            if self.last_adopt_key == target.key and now - self.last_adopt_at < RETRY_BACKOFF_MS:
                return False
            self.last_adopt_key = target.key
            self.last_adopt_at = now
            self.player.play_context(room["queue"], room["queueIndex"], 0, now, self.stats)
            self.player.seek(projected)
            return True

        ended = target.dur > 0 and self.player.pos >= target.dur - END_EPSILON_MS \
            and not self.player.is_playing
        if ended and self.logic == "v1":
            return False

        changed = False
        if abs(self.player.pos - projected) > DRIFT_MS:
            self.player.seek(projected)
            changed = True

        if self.logic == "v1":
            # ← 现状：拿 isPlaying 当「用户意图」，缓冲窗口里必然误判
            if room["playing"] != self.player.is_playing:
                self.player.toggle(now, "engine", self.stats, room["playing"])
                changed = True
        else:
            intends = self._intends(room)
            if self._is_host(room):
                # 房主是播放态的唯一权威：adopt 只负责「对齐到房间这首」，
                # 播放/暂停一律由房主自己按，引擎绝不替他停，也不替他放。
                pass
            else:
                if room["playing"] != intends and not ended:
                    self.player.toggle(now, "engine", self.stats, room["playing"])
                    changed = True
        return changed

    def _intends(self, room) -> bool:
        """用户的意图（playWhenReady）。缓冲、切歌都不该改变它。"""
        return self.player.intent

    def _report_playing(self, room) -> bool:
        """上报给房间的播放态：队尾真的放完了就算暂停，其余按意图。"""
        return self.player.intent and not self.player.at_queue_end

    def _push(self, room, target: Song, now: int):
        if self.player.key is None:
            return
        same = self.player.key == target.key
        if not same:
            if not self._is_host(room):
                return
            if not any(s.key == self.player.key for s in room["queue"]):
                return
        if self.logic == "v1":
            payload = (same, self.player.is_playing)
        else:
            payload = (same, self._report_playing(room))
        # v2：意图变了就别等 2.5s 节流，但要防刷
        force = self.logic == "v2" and payload != self.last_pushed
        gap = 600 if force else PUSH_GAP_MS
        if now - self.last_push_at < gap:
            return
        self.last_push_at = now
        self.last_pushed = payload
        self.server.push(
            self.code, self.uid,
            None if same else self.player.queue[self.player.index],
            self.player.pos,
            payload[1],
            now=now,
        )

    # -- 用户动作 --
    def user_play(self, now: int):
        self.player.user_intent = True
        self.player.play(now)

    def user_pause(self, now: int, is_host: bool):
        self.player.user_intent = False
        self.player.pause(now, "user", self.stats, False)
        if not is_host:
            self.follow = False            # 成员自己按暂停 = 关跟听（与 RoomView 一致）


# ---------------------------------------------------------------- 场景

def run_scenario(seed: int, logic: str, verbose: bool = False, warm: bool = False,
                 chaos: bool = False) -> Stats:
    rng = random.Random(seed)
    stats = Stats(verbose)
    srv = Server(seed)

    songs = [Song("s1", "tx", "第一首", 210_000),
             Song("s2", "tx", "第二首", 180_000),
             Song("s3", "tx", "第三首", 240_000)]

    host = Client("房主", "u-host", srv, rng, logic, stats, host=True)
    m1 = Client("成员1", "u-m1", srv, rng, logic, stats)
    m2 = Client("成员2", "u-m2", srv, rng, logic, stats)

    # 房主本来就放着第一首
    host.player.play_context(songs, 0, 0, 0, stats)
    host.player.user_intent = True

    if verbose:
        print(f"--- seed={seed} logic={logic} {'warm' if warm else 'cold'} ---")

    code = srv.create("u-host", "我的房间")
    host.code = code
    if warm:
        # 模拟「房间本来就是播放中」（0.7.73 里只有 skip 之后才会这样）
        room = srv.rooms[code]
        room["queue"] = [songs[0]]
        room["playing"] = True
        room["positionMs"] = 0
        room["pushedAtMs"] = 0

    clients = [host, m1, m2]
    ticks_at = {c.uid: rng.randint(0, POLL_MS) for c in clients}

    last_room_playing = False
    joined = {m1.uid: False, m2.uid: False}
    added = 0

    total_ms = 12 * 60 * 1000
    now = 0
    while now < total_ms:
        # 房主加歌（真机上就是进房后从歌单里挑几首）
        if added < 3 and now >= 1_000 + added * 1_500:
            song = songs[added]
            srv.add_song(code, "u-host", song, now)
            added += 1
            host.last_adopted_key = None
            for c in clients:
                if c.code:
                    ticks_at[c.uid] = now + 200            # 加歌后 pokeNow
            if verbose:
                print(f"{now:>7} 房主加歌：{song.title}")

        # 成员陆续进房
        for m, delay in ((m1, 4_000), (m2, 9_000)):
            if not joined[m.uid] and now >= delay:
                srv.join(code, m.uid)
                m.code = code
                joined[m.uid] = True
                if verbose:
                    print(f"{now:>7} {m.name} 进房")

        # 用户操作
        if now == 60_000:
            host.user_pause(now, True)      # 房主自己按暂停
            if verbose:
                print(f"{now:>7} 房主按暂停（用户意图：停）")
        if now == 66_000:
            host.user_play(now)             # 再按播放
            if verbose:
                print(f"{now:>7} 房主按播放（用户意图：放）")
        if now == 210_000 and joined[m1.uid]:
            m1.user_pause(now, False)       # 成员自己暂停 = 关跟听
            if verbose:
                print(f"{now:>7} 成员1 按暂停（关跟听）")
        if now == 240_000 and joined[m1.uid]:
            m1.user_play(now)
            m1.follow = True
            if verbose:
                print(f"{now:>7} 成员1 重新跟听")
        if now == 150_000 and joined[m1.uid]:
            m1.online = False               # 成员切后台/断网一阵
        if now == 158_000 and joined[m1.uid]:
            m1.online = True

        # 随机事件：房主切歌 / 成员加歌 / 房主删歌 / 房主拖排序
        if chaos and now >= 90_000 and now % 1_000 == 0 and rng.random() < 0.015:
            room_now = srv.rooms[code]
            pick = rng.random()
            if pick < 0.45 and room_now["queue"]:
                nxt = min(room_now["queueIndex"] + 1, len(room_now["queue"]) - 1)
                srv.skip(code, "u-host", nxt, now)
                if verbose:
                    print(f"{now:>7} 房主点下一首")
            elif pick < 0.75 and len(room_now["queue"]) < 8:
                extra = Song(f"x{now}", "tx", f"加曲{now}", rng.choice([150_000, 200_000, 260_000]))
                srv.add_song(code, m1.uid if joined[m1.uid] else "u-host", extra, now)
                if verbose:
                    print(f"{now:>7} 成员加歌 {extra.title}")
            elif pick < 0.9 and len(room_now["queue"]) > 1:
                idx = 0 if room_now["queueIndex"] != 0 else len(room_now["queue"]) - 1
                srv.remove_song(code, "u-host", idx, now)
                if verbose:
                    print(f"{now:>7} 房主删歌 #{idx}")
            elif len(room_now["queue"]) > 1:
                keys = [s.key for s in room_now["queue"]]
                srv.reorder(code, "u-host", keys[1:] + keys[:1])
                if verbose:
                    print(f"{now:>7} 房主拖排序")
            for c in clients:
                if c.code:
                    ticks_at[c.uid] = now + 150

        # 引擎 tick
        for c in clients:
            if c.code and now >= ticks_at[c.uid]:
                c.tick(now)
                ticks_at[c.uid] = now + POLL_MS + rng.randint(-150, 150)

        # 播放器推进
        for c in clients:
            c.player.tick(now, STEP_MS)

        # 观测：用户想听、机器却没声音（排除缓冲/准备、以及队列真的放完了）
        room = srv.rooms[code]
        lost = host.player.user_intent and not host.player.is_playing \
            and now >= host.player.buffering_until and not host.player.at_queue_end
        if lost:
            stats.stuck_paused_ms += STEP_MS
        if not room["playing"] and host.player.user_intent and not host.player.at_queue_end:
            stats.room_says_paused_ms += STEP_MS
        if room["playing"] != last_room_playing:
            stats.room_pauses += 1 if not room["playing"] else 0
            last_room_playing = room["playing"]

        # 追踪
        if verbose and now % 5_000 == 0:
            r = srv.rooms[code]
            print(f"    t={now//1000:>3}s room(play={int(r['playing'])} idx={r['queueIndex']} "
                  f"pos={r['positionMs']//1000}s) | 房主(intent={int(host.player.intent)} "
                  f"playing={int(host.player.is_playing)} pos={host.player.pos//1000}s) "
                  f"| 成员1(intent={int(m1.player.intent)} playing={int(m1.player.is_playing)})")

        now += STEP_MS

    return stats


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--logic", choices=["v1", "v2", "both"], default="both")
    ap.add_argument("--scenario", choices=["cold", "warm", "both"], default="both")
    ap.add_argument("--chaos", action="store_true", help="加入房主切歌/成员加歌/删歌/排序等随机操作")
    ap.add_argument("--seeds", type=int, default=10)
    ap.add_argument("--verbose", "-v", action="store_true")
    args = ap.parse_args()

    runs = ["v1", "v2"] if args.logic == "both" else [args.logic]
    scenes = ["cold", "warm"] if args.scenario == "both" else [args.scenario]
    print(f"{'场景':<6}{'逻辑':<6}{'种子':<6}{'引擎误停':<10}{'房间转暂停':<12}"
          f"{'没声音':<10}{'房间挂着暂停':<14}{'引擎换歌'}")
    for scene in scenes:
        for logic in runs:
            total_pause = total_stuck = total_room = total_skip = 0
            for seed in range(args.seeds):
                st = run_scenario(seed, logic, verbose=args.verbose,
                                  warm=(scene == "warm"), chaos=args.chaos)
                total_pause += st.engine_pauses
                total_stuck += st.stuck_paused_ms
                total_room += st.room_says_paused_ms
                total_skip += st.auto_skips
                print(f"{scene:<8}{logic:<8}{seed:<8}{st.engine_pauses:<12}{st.room_pauses:<14}"
                      f"{st.stuck_paused_ms / 1000:>7.1f}s  {st.room_says_paused_ms / 1000:>10.1f}s"
                      f"  {st.auto_skips:>6}")
                if args.verbose:
                    for line in st.lines:
                        print("   ", line)
            n = max(1, args.seeds)
            print(f"  合计 {scene}/{logic}: 引擎误停 {total_pause} 次 / {args.seeds} 局，"
                  f"平均每局没声音 {total_stuck / n / 1000:.1f}s，"
                  f"房间挂着暂停 {total_room / n / 1000:.1f}s，引擎换歌 {total_skip / n:.1f} 次\n")


if __name__ == "__main__":
    main()
