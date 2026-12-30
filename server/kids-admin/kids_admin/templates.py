"""HTML templates for the KidsHome admin cabinet: server-rendered, escaped, no JS."""

import html
import json

ROLE_LABELS = {"superadmin": "Суперадмин", "support": "Поддержка"}
REQUEST_STATUS_LABELS = {"pending": "Ожидает", "approved": "Одобрена", "rejected": "Отклонена"}
TIME_STATUS_LABELS = {"pending": "Ожидает", "approved": "Одобрен", "rejected": "Отклонён"}


def esc(value):
    return html.escape("" if value is None else str(value), quote=True)


def dt(iso):
    if not iso:
        return "—"
    text = str(iso)
    # "2026-12-30T01:55:45Z" -> "30.12.2026 01:55 UTC"
    if len(text) >= 16 and text[4] == "-" and text[10] == "T":
        return "%s.%s.%s %s UTC" % (text[8:10], text[5:7], text[0:4], text[11:16])
    return text


def badge(text, css_class="neutral"):
    return '<span class="badge %s">%s</span>' % (css_class, esc(text))


def status_badge(status):
    css = {"pending": "warn", "approved": "ok", "rejected": "bad"}.get(status, "neutral")
    label = REQUEST_STATUS_LABELS.get(status, status or "—")
    return badge(label, css)


def nav(admin, csrf, active):
    items = [
        ("requests", "/requests", "Заявки"),
        ("families", "/families", "Семьи"),
        ("audit", "/audit", "Аудит"),
    ]
    if admin and admin.get("role") == "superadmin":
        items.append(("admins", "/admins", "Администраторы"))
    items.append(("account", "/account", "Аккаунт"))
    links = []
    for key, href, label in items:
        cls = "active" if key == active else ""
        links.append('<a class="%s" href="%s">%s</a>' % (cls, href, esc(label)))
    who = "%s · %s" % (esc(admin.get("login", "")), esc(ROLE_LABELS.get(admin.get("role", ""), admin.get("role", ""))))
    logout = (
        '<form method="post" action="/logout" class="logout">'
        '<input type="hidden" name="csrf" value="%s">'
        '<button type="submit" class="linklike">Выйти</button></form>' % esc(csrf)
    )
    return (
        '<header class="topbar"><div class="brand"><a href="/">KidsHome · Админ-кабинет</a></div>'
        '<nav>%s</nav><div class="who"><span>%s</span>%s</div></header>'
        % ("".join(links), who, logout)
    )


def layout(title, content, admin=None, csrf=None, active="", ok="", err=""):
    banners = ""
    if ok:
        banners += '<div class="alert ok">%s</div>' % esc(ok)
    if err:
        banners += '<div class="alert err">%s</div>' % esc(err)
    head = nav(admin, csrf, active) if admin else ""
    return (
        '<!DOCTYPE html><html lang="ru"><head><meta charset="utf-8">'
        '<meta name="viewport" content="width=device-width, initial-scale=1">'
        '<title>%s — KidsHome Admin</title>'
        '<link rel="stylesheet" href="/static/admin.css"></head><body>'
        '%s<main class="container">%s%s</main></body></html>'
        % (esc(title), head, banners, content)
    )


def error_page(title, message):
    content = '<section class="card"><h1>%s</h1><p>%s</p><p><a href="/">На главную</a></p></section>' % (
        esc(title), esc(message)
    )
    return layout(title, content)


def login_page(csrf, next_url="", error="", ok=""):
    content = (
        '<section class="card login-card"><h1>Вход в админ-кабинет</h1>'
        '<p class="muted">Логин, пароль и код из приложения-аутентификатора (TOTP).</p>'
        '<form method="post" action="/login" autocomplete="off">'
        '<input type="hidden" name="csrf" value="%s">'
        '<input type="hidden" name="next" value="%s">'
        '<label>Логин<input name="login" type="text" maxlength="64" required autocomplete="username"></label>'
        '<label>Пароль<input name="password" type="password" maxlength="200" required autocomplete="current-password"></label>'
        '<label>Код TOTP<input name="totp" type="text" inputmode="numeric" maxlength="10" required autocomplete="one-time-code" placeholder="6 цифр"></label>'
        '<button type="submit" class="btn primary">Войти</button>'
        '</form></section>'
        % (esc(csrf), esc(next_url))
    )
    return layout("Вход", content, ok=ok, err=error)


def dashboard_page(stats, recent_audit, admin, csrf):
    cards = (
        '<div class="cards">'
        '<a class="stat" href="/requests"><div class="num">%d</div><div class="lbl">Заявок ожидает</div></a>'
        '<a class="stat" href="/families"><div class="num">%d</div><div class="lbl">Семей</div></a>'
        '<a class="stat" href="/families"><div class="num">%d</div><div class="lbl">Устройств</div></a>'
        '<a class="stat" href="/audit"><div class="num">%d</div><div class="lbl">Событий за 24 ч</div></a>'
        '</div>'
        % (stats["pending"], stats["families"], stats["devices"], stats["events_24h"])
    )
    rows = "".join(
        '<tr><td>%s</td><td>%s</td><td>%s</td><td><code>%s</code></td></tr>'
        % (
            esc(dt(item.get("created_at"))),
            esc("%s%s" % (item.get("actor_type") or "", (":" + item["actor_id"]) if item.get("actor_id") else "")),
            esc(item.get("action", "")),
            esc(json.dumps(item.get("metadata") or {}, ensure_ascii=False, sort_keys=True)),
        )
        for item in recent_audit
    ) or '<tr><td colspan="4" class="muted">Событий пока нет</td></tr>'
    content = (
        '<h1>Обзор</h1>%s'
        '<section class="card"><h2>Последние события аудита</h2>'
        '<div class="table-wrap"><table><thead><tr><th>Время</th><th>Актор</th><th>Действие</th><th>Данные</th></tr></thead>'
        '<tbody>%s</tbody></table></div>'
        '<p><a href="/audit">Весь аудит</a></p></section>'
        % (cards, rows)
    )
    return layout("Обзор", content, admin=admin, csrf=csrf, active="dashboard")


def _request_forms(req, families, csrf):
    rid = req["id"]
    options = ['<option value="new">Новая семья</option>']
    for family in families:
        options.append(
            '<option value="%d">#%d — %s</option>' % (family["id"], family["id"], esc(family.get("name", "")))
        )
    select = '<select name="family_choice">%s</select>' % "".join(options)
    return (
        '<div class="card request" id="req-%d">'
        '<div class="req-head"><b>Заявка #%d</b> %s</div>'
        '<dl class="kv"><dt>Имя</dt><dd>%s</dd><dt>MAX user ID</dt><dd><code>%s</code></dd>'
        '<dt>Создана</dt><dd>%s</dd></dl>'
        '<form method="post" action="/requests/%d/decide" class="approve-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<input type="hidden" name="decision" value="approved">'
        '<label>Семья %s</label>'
        '<label>Заметка <input name="note" maxlength="500" placeholder="необязательно"></label>'
        '<button type="submit" class="btn primary">Одобрить</button></form>'
        '<form method="post" action="/requests/%d/decide" class="reject-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<input type="hidden" name="decision" value="rejected">'
        '<label>Причина <input name="note" maxlength="500" placeholder="необязательно"></label>'
        '<button type="submit" class="btn danger">Отклонить</button></form>'
        '</div>'
        % (rid, rid, status_badge(req.get("status")), esc(req.get("display_name") or "—"),
           esc(req.get("max_user_id") or ""), esc(dt(req.get("created_at"))),
           rid, esc(csrf), select, rid, esc(csrf))
    )


def requests_page(pending, decided, families, admin, csrf, ok="", err=""):
    pending_html = "".join(_request_forms(r, families, csrf) for r in pending)
    if not pending_html:
        pending_html = '<div class="card muted">Новых заявок нет.</div>'
    rows = "".join(
        '<tr><td>%d</td><td><code>%s</code></td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td></tr>'
        % (
            r["id"], esc(r.get("max_user_id") or ""), esc(r.get("display_name") or "—"),
            status_badge(r.get("status")),
            ('<a href="/families/%d">#%d</a>' % (r["family_id"], r["family_id"])) if r.get("family_id") else "—",
            esc(r.get("decided_by") or "—"), esc(dt(r.get("decided_at"))),
            esc(dt(r.get("created_at"))), esc(r.get("note") or ""),
        )
        for r in decided
    ) or '<tr><td colspan="9" class="muted">Обработанных заявок нет</td></tr>'
    content = (
        '<h1>Заявки родителей</h1>'
        '<h2>Ожидают решения (%d)</h2>%s'
        '<section class="card"><h2>Обработанные</h2><div class="table-wrap"><table>'
        '<thead><tr><th>#</th><th>MAX user ID</th><th>Имя</th><th>Статус</th><th>Семья</th>'
        '<th>Кто решил</th><th>Решена</th><th>Создана</th><th>Заметка</th></tr></thead>'
        '<tbody>%s</tbody></table></div></section>'
        % (len(pending), pending_html, rows)
    )
    return layout("Заявки", content, admin=admin, csrf=csrf, active="requests", ok=ok, err=err)


def families_page(families, admin, csrf, ok="", err=""):
    rows = "".join(
        '<tr><td>%d</td><td><a href="/families/%d">%s</a></td><td>%s</td>'
        '<td><a class="btn small" href="/families/%d">Открыть</a></td></tr>'
        % (f["id"], f["id"], esc(f.get("name") or "—"), esc(dt(f.get("created_at"))), f["id"])
        for f in families
    ) or '<tr><td colspan="4" class="muted">Семей пока нет</td></tr>'
    content = (
        '<h1>Семьи</h1>'
        '<section class="card"><h2>Создать семью</h2>'
        '<form method="post" action="/families" class="row-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<label>Название <input name="name" maxlength="120" required></label>'
        '<button type="submit" class="btn">Создать</button></form></section>'
        '<section class="card"><div class="table-wrap"><table><thead><tr><th>#</th><th>Название</th>'
        '<th>Создана</th><th></th></tr></thead><tbody>%s</tbody></table></div></section>'
        % (esc(csrf), rows)
    )
    return layout("Семьи", content, admin=admin, csrf=csrf, active="families", ok=ok, err=err)


def family_page(family, parents, children, devices, codes, time_requests, new_code,
                admin, csrf, ok="", err=""):
    fid = family["id"]
    child_names = {c["id"]: c["name"] for c in children}

    parents_rows = "".join(
        '<tr><td>%d</td><td><code>%s</code></td><td>%s</td><td>%s</td></tr>'
        % (p["id"], esc(p.get("max_user_id") or ""), esc(p.get("display_name") or "—"),
           esc(dt(p.get("created_at"))))
        for p in parents
    ) or '<tr><td colspan="4" class="muted">Родителей нет</td></tr>'

    children_rows = "".join(
        '<tr><td>%d</td><td><form method="post" action="/children/%d/rename" class="inline-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<input name="name" value="%s" maxlength="120" required>'
        '<button type="submit" class="btn small">Переименовать</button></form></td><td>%s</td></tr>'
        % (c["id"], c["id"], esc(csrf), esc(c.get("name") or ""), esc(dt(c.get("created_at"))))
        for c in children
    ) or '<tr><td colspan="3" class="muted">Детей нет</td></tr>'

    devices_rows = "".join(
        '<tr><td><a href="/devices/%d">%d</a></td><td><a href="/devices/%d">%s</a></td>'
        '<td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td></tr>'
        % (
            d["id"], d["id"], d["id"], esc(d.get("name") or "—"),
            esc(child_names.get(d.get("child_id"), "—")),
            "Да" if d.get("online_access_enabled") else "Нет",
            esc(d.get("policy_version")),
            esc(dt(d.get("last_sync_at"))),
            esc(d.get("vpn_state") or "—"),
            esc(d.get("do_state") or "—"),
            badge("Отозвано", "bad") if d.get("revoked_at") else badge("Активно", "ok"),
        )
        for d in devices
    ) or '<tr><td colspan="9" class="muted">Устройств нет</td></tr>'

    child_options = ['<option value="">— без ребёнка —</option>'] + [
        '<option value="%d">%s</option>' % (c["id"], esc(c.get("name") or "")) for c in children
    ]

    code_banner = ""
    if new_code:
        code_banner = (
            '<div class="alert ok code-banner"><div>Код привязки (действует до %s):</div>'
            '<div class="big-code">%s</div>'
            '<div class="muted">Введите код в PIN-разделе KidsHome на устройстве ребёнка. Код показывается один раз.</div></div>'
            % (esc(dt(new_code.get("expires_at"))), esc(new_code.get("code")))
        )

    codes_rows = "".join(
        '<tr><td>%d</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td></tr>'
        % (
            c["id"], esc(child_names.get(c.get("child_id"), "—")), esc(c.get("device_name") or "—"),
            esc(dt(c.get("created_at"))), esc(dt(c.get("expires_at"))),
            esc(dt(c.get("used_at"))) if c.get("used_at") else "—",
            ('<a href="/devices/%d">#%d</a>' % (c["device_id"], c["device_id"])) if c.get("device_id") else "—",
        )
        for c in codes[:20]
    ) or '<tr><td colspan="7" class="muted">Кодов привязки не было</td></tr>'

    tr_rows = "".join(
        '<tr><td>%d</td><td>%s</td><td><code>%s</code></td><td>%s</td><td>%s</td><td>%s</td><td>%s</td></tr>'
        % (
            t["id"], esc(t.get("device_id")), esc(t.get("package_name") or ""),
            esc(t.get("minutes")), esc(TIME_STATUS_LABELS.get(t.get("status"), t.get("status") or "—")),
            esc(dt(t.get("created_at"))), esc(t.get("decided_by") or "—"),
        )
        for t in time_requests[:20]
    )

    content = (
        '<p class="crumbs"><a href="/families">← Все семьи</a></p>'
        '<h1>Семья #%d — %s</h1><p class="muted">Создана: %s</p>'
        '%s'
        '<section class="card"><h2>Родители</h2><div class="table-wrap"><table>'
        '<thead><tr><th>#</th><th>MAX user ID</th><th>Имя</th><th>Добавлен</th></tr></thead>'
        '<tbody>%s</tbody></table></div>'
        '<form method="post" action="/families/%d/parents" class="row-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<label>MAX user ID <input name="max_user_id" maxlength="64" required></label>'
        '<label>Имя <input name="display_name" maxlength="120"></label>'
        '<button type="submit" class="btn">Добавить родителя</button></form></section>'
        '<section class="card"><h2>Дети</h2><div class="table-wrap"><table>'
        '<thead><tr><th>#</th><th>Имя</th><th>Добавлен</th></tr></thead><tbody>%s</tbody></table></div>'
        '<form method="post" action="/families/%d/children" class="row-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<label>Имя <input name="name" maxlength="120" required></label>'
        '<button type="submit" class="btn">Добавить ребёнка</button></form></section>'
        '<section class="card"><h2>Устройства</h2><div class="table-wrap"><table>'
        '<thead><tr><th>#</th><th>Название</th><th>Ребёнок</th><th>Онлайн-доступ</th>'
        '<th>Версия политики</th><th>Последняя синхронизация</th><th>VPN</th><th>DO</th><th>Статус</th></tr></thead>'
        '<tbody>%s</tbody></table></div>'
        '<p class="muted">Политики приложений настраивает родитель в MAX-боте; в кабинете доступен просмотр политики и сервисные действия (имя, отзыв, код привязки).</p></section>'
        '<section class="card"><h2>Код привязки устройства</h2>'
        '<form method="post" action="/families/%d/pairing-codes" class="row-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<label>Ребёнок <select name="child_id">%s</select></label>'
        '<label>Название устройства <input name="device_name" maxlength="120"></label>'
        '<button type="submit" class="btn primary">Создать код (10 мин)</button></form>'
        '<div class="table-wrap"><table><thead><tr><th>#</th><th>Ребёнок</th><th>Устройство</th>'
        '<th>Создан</th><th>Действует до</th><th>Использован</th><th>Устройство</th></tr></thead>'
        '<tbody>%s</tbody></table></div></section>'
        '<section class="card"><h2>Запросы времени</h2><div class="table-wrap"><table>'
        '<thead><tr><th>#</th><th>Устройство</th><th>Приложение</th><th>Минут</th>'
        '<th>Статус</th><th>Создан</th><th>Кто решил</th></tr></thead>'
        '<tbody>%s</tbody></table></div></section>'
        % (
            fid, esc(family.get("name") or "—"), esc(dt(family.get("created_at"))),
            code_banner,
            parents_rows, fid, esc(csrf),
            children_rows, fid, esc(csrf),
            devices_rows,
            fid, esc(csrf), "".join(child_options), codes_rows,
            tr_rows or '<tr><td colspan="7" class="muted">Запросов времени не было</td></tr>',
        )
    )
    return layout("Семья #%d" % fid, content, admin=admin, csrf=csrf, active="families",
                  ok=ok, err=err)


def device_page(device, family, policy, admin, csrf, ok="", err=""):
    did = device["id"]
    payload = policy.get("payload")
    policy_text = json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) if payload is not None else "Политика ещё не создана"
    fields = [
        ("ID", str(did)), ("Семья", "#%d — %s" % (family["id"], family.get("name") or "—")),
        ("Название", device.get("name") or "—"), ("Ребёнок", str(device.get("child_id") or "—")),
        ("Создано", dt(device.get("created_at"))),
        ("Отозвано", dt(device.get("revoked_at")) if device.get("revoked_at") else "нет"),
        ("Онлайн-доступ", "включён" if device.get("online_access_enabled") else "выключен"),
        ("Интервал синхронизации", "%s мин" % device.get("sync_interval_minutes")),
        ("Версия политики", str(device.get("policy_version"))),
        ("Последняя синхронизация", dt(device.get("last_sync_at"))),
        ("VPN", device.get("vpn_state") or "—"), ("Device Owner", device.get("do_state") or "—"),
        ("Версия приложения", device.get("app_version") or "—"),
    ]
    kv = "".join('<dt>%s</dt><dd>%s</dd>' % (esc(k), esc(v)) for k, v in fields)
    revoke_form = ""
    if not device.get("revoked_at"):
        revoke_form = (
            '<form method="post" action="/devices/%d/revoke" class="row-form">'
            '<input type="hidden" name="csrf" value="%s">'
            '<button type="submit" class="btn danger">Отозвать устройство</button>'
            '<span class="muted">Устройство потеряет доступ к синхронизации.</span></form>'
            % (did, esc(csrf))
        )
    content = (
        '<p class="crumbs"><a href="/families/%d">← Семья #%d</a></p>'
        '<h1>Устройство #%d — %s</h1>'
        '<section class="card"><dl class="kv">%s</dl></section>'
        '<section class="card"><h2>Переименовать</h2>'
        '<form method="post" action="/devices/%d/rename" class="row-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<label>Название <input name="name" value="%s" maxlength="120"></label>'
        '<button type="submit" class="btn">Сохранить</button></form></section>'
        '<section class="card"><h2>Отзыв</h2>%s</section>'
        '<section class="card"><h2>Политика (просмотр)</h2>'
        '<p class="muted">Версия %s · создана %s · источник %s</p>'
        '<pre class="code">%s</pre></section>'
        % (
            family["id"], family["id"], did, esc(device.get("name") or "—"), kv,
            did, esc(csrf), esc(device.get("name") or ""),
            revoke_form or '<p class="muted">Устройство отозвано.</p>',
            esc(policy.get("version")), esc(dt(policy.get("created_at"))), esc(policy.get("created_by") or "—"),
            esc(policy_text),
        )
    )
    return layout("Устройство #%d" % did, content, admin=admin, csrf=csrf, active="families",
                  ok=ok, err=err)


def admins_page(users, me_id, admin, csrf, ok="", err="", created=None, reset=None):
    rows = []
    for user in users:
        uid = user["id"]
        is_self = uid == me_id
        state = badge("Отключён", "bad") if user.get("disabled") else badge("Активен", "ok")
        totp = "Да" if user.get("totp_enabled") else "Нет"
        actions = ""
        if not is_self:
            toggle = "enable" if user.get("disabled") else "disable"
            toggle_label = "Включить" if user.get("disabled") else "Отключить"
            other_roles = ["support", "superadmin"]
            options = "".join(
                '<option value="%s"%s>%s</option>'
                % (r, " selected" if r == user.get("role") else "", esc(ROLE_LABELS[r]))
                for r in other_roles
            )
            actions = (
                '<form method="post" action="/admins/%d/action" class="action-form">'
                '<input type="hidden" name="csrf" value="%s">'
                '<input type="hidden" name="action" value="%s">'
                '<button type="submit" class="btn small">%s</button></form>'
                '<form method="post" action="/admins/%d/action" class="action-form">'
                '<input type="hidden" name="csrf" value="%s">'
                '<input type="hidden" name="action" value="role">'
                '<select name="role">%s</select>'
                '<button type="submit" class="btn small">Сменить роль</button></form>'
                '<form method="post" action="/admins/%d/action" class="action-form">'
                '<input type="hidden" name="csrf" value="%s">'
                '<input type="hidden" name="action" value="reset_password">'
                '<button type="submit" class="btn small">Сбросить пароль</button></form>'
                '<form method="post" action="/admins/%d/action" class="action-form">'
                '<input type="hidden" name="csrf" value="%s">'
                '<input type="hidden" name="action" value="reset_totp">'
                '<button type="submit" class="btn small">Сбросить TOTP</button></form>'
                % (uid, esc(csrf), toggle, esc(toggle_label),
                   uid, esc(csrf), options,
                   uid, esc(csrf), uid, esc(csrf))
            )
        else:
            actions = '<span class="muted">это вы — пароль меняется в «Аккаунте»</span>'
        rows.append(
            '<tr><td>%d</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td>%s</td><td class="actions">%s</td></tr>'
            % (uid, esc(user.get("login")), esc(ROLE_LABELS.get(user.get("role"), user.get("role"))),
               state, totp, esc(dt(user.get("created_at"))), actions)
        )
    secrets_html = ""
    if created:
        secrets_html = (
            '<div class="alert secret"><h2>Администратор создан: %s</h2>'
            '<p>Сохраните данные сейчас — пароль и TOTP-секрет больше не показываются.</p>'
            '<dl class="kv"><dt>Логин</dt><dd><code>%s</code></dd>'
            '<dt>Роль</dt><dd>%s</dd>'
            '<dt>Пароль</dt><dd><code class="secret-val">%s</code></dd>'
            '<dt>TOTP-секрет</dt><dd><code class="secret-val">%s</code></dd>'
            '<dt>otpauth URI</dt><dd><code class="secret-val uri">%s</code></dd></dl></div>'
            % (esc(created["login"]), esc(created["login"]), esc(ROLE_LABELS.get(created["role"], created["role"])),
               esc(created["password"]), esc(created["totp_secret"]), esc(created["otpauth_uri"]))
        )
    if reset:
        if reset["kind"] == "password":
            body = '<dt>Новый пароль</dt><dd><code class="secret-val">%s</code></dd>' % esc(reset["password"])
            title = "Пароль сброшен: %s" % esc(reset["login"])
        else:
            body = (
                '<dt>TOTP-секрет</dt><dd><code class="secret-val">%s</code></dd>'
                '<dt>otpauth URI</dt><dd><code class="secret-val uri">%s</code></dd>'
                % (esc(reset["totp_secret"]), esc(reset["otpauth_uri"]))
            )
            title = "TOTP сброшен: %s" % esc(reset["login"])
        secrets_html = (
            '<div class="alert secret"><h2>%s</h2>'
            '<p>Сохраните данные сейчас — они больше не показываются. Сессии администратора отозваны.</p>'
            '<dl class="kv">%s</dl></div>' % (title, body)
        )
    content = (
        '<h1>Администраторы</h1>%s'
        '<section class="card"><h2>Создать администратора</h2>'
        '<form method="post" action="/admins" class="row-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<label>Логин <input name="login" maxlength="64" required pattern="[A-Za-z0-9._@-]{2,64}"></label>'
        '<label>Роль <select name="role"><option value="support">Поддержка</option>'
        '<option value="superadmin">Суперадмин</option></select></label>'
        '<button type="submit" class="btn primary">Создать</button></form>'
        '<p class="muted">Пароль и TOTP-секрет генерируются автоматически и показываются один раз.</p></section>'
        '<section class="card"><div class="table-wrap"><table>'
        '<thead><tr><th>#</th><th>Логин</th><th>Роль</th><th>Статус</th><th>TOTP</th><th>Создан</th><th>Действия</th></tr></thead>'
        '<tbody>%s</tbody></table></div></section>'
        % (secrets_html, esc(csrf), "".join(rows) or '<tr><td colspan="7" class="muted">Нет администраторов</td></tr>')
    )
    return layout("Администраторы", content, admin=admin, csrf=csrf, active="admins", ok=ok, err=err)


def audit_page(items, filters, admin, csrf, ok="", err=""):
    rows = "".join(
        '<tr><td>%s</td><td>%s%s</td><td>%s</td><td><code>%s</code></td><td>%s</td><td>%s</td></tr>'
        % (
            esc(dt(item.get("created_at"))),
            esc(item.get("actor_type") or ""),
            ("<br><code>" + esc(item["actor_id"]) + "</code>") if item.get("actor_id") else "",
            ('<a href="/families/%d">#%d</a>' % (item["family_id"], item["family_id"])) if item.get("family_id") else "—",
            esc(item.get("action") or ""),
            esc("%s %s" % (item.get("entity") or "", item.get("entity_id") or "")).strip() or "—",
            esc(json.dumps(item.get("metadata") or {}, ensure_ascii=False, sort_keys=True)),
        )
        for item in items
    ) or '<tr><td colspan="6" class="muted">Событий нет</td></tr>'
    limit = filters.get("limit", 50)
    limit_options = "".join(
        '<option value="%d"%s>%d</option>' % (n, " selected" if n == limit else "", n)
        for n in (50, 100, 200)
    )
    content = (
        '<h1>Аудит</h1>'
        '<section class="card"><form method="get" action="/audit" class="row-form">'
        '<label>ID семьи <input name="family_id" inputmode="numeric" value="%s" maxlength="12"></label>'
        '<label>Действие (префикс) <input name="action" value="%s" maxlength="64"></label>'
        '<label>Лимит <select name="limit">%s</select></label>'
        '<button type="submit" class="btn">Показать</button></form>'
        '<p class="muted">Журнал хранится 90 дней. PIN, SMS, контакты и экран не записываются.</p></section>'
        '<section class="card"><div class="table-wrap"><table>'
        '<thead><tr><th>Время</th><th>Актор</th><th>Семья</th><th>Действие</th><th>Объект</th><th>Данные</th></tr></thead>'
        '<tbody>%s</tbody></table></div></section>'
        % (esc(filters.get("family_id", "")), esc(filters.get("action", "")), limit_options, rows)
    )
    return layout("Аудит", content, admin=admin, csrf=csrf, active="audit", ok=ok, err=err)


def account_page(admin, csrf, ok="", err=""):
    content = (
        '<h1>Аккаунт</h1>'
        '<section class="card"><dl class="kv"><dt>Логин</dt><dd><code>%s</code></dd>'
        '<dt>Роль</dt><dd>%s</dd></dl></section>'
        '<section class="card"><h2>Смена пароля</h2>'
        '<form method="post" action="/account/password" class="col-form">'
        '<input type="hidden" name="csrf" value="%s">'
        '<label>Текущий пароль<input type="password" name="current_password" maxlength="200" required autocomplete="current-password"></label>'
        '<label>Новый пароль<input type="password" name="new_password" maxlength="128" required autocomplete="new-password"></label>'
        '<label>Повторите новый пароль<input type="password" name="new_password2" maxlength="128" required autocomplete="new-password"></label>'
        '<p class="muted">Не короче 12 символов, буквы и цифры. Остальные сессии будут завершены.</p>'
        '<button type="submit" class="btn primary">Изменить пароль</button></form></section>'
        % (esc(admin.get("login")), esc(ROLE_LABELS.get(admin.get("role"), admin.get("role"))), esc(csrf))
    )
    return layout("Аккаунт", content, admin=admin, csrf=csrf, active="account", ok=ok, err=err)
