"""Validation and defaults for the KidsHome policy payload."""

import json

ALLOWED_TIME_MODES = ("not_configured", "unlimited", "limited")
ALLOWED_SYNC_INTERVALS = (15, 30, 60, 120, 240)
MAX_POLICY_BYTES = 64 * 1024
MAX_APPS = 500
MAX_GROUPS = 200
MAX_GRANTS = 500


class PolicyError(ValueError):
    pass


def default_policy(sync_interval_minutes=30):
    return {
        "online_access_enabled": False,
        "sync_interval_minutes": sync_interval_minutes,
        "apps": [],
        "groups": [],
        "limits": {},
        "extra_time_grants": [],
    }


def _is_int(value):
    return isinstance(value, int) and not isinstance(value, bool)


def _check_str(value, name, max_len=255, required=False):
    if value is None:
        value = ""
    if not isinstance(value, str):
        raise PolicyError("%s must be a string" % name)
    if required and not value.strip():
        raise PolicyError("%s must not be empty" % name)
    if len(value) > max_len:
        raise PolicyError("%s is too long" % name)
    return value


def validate_policy_payload(payload, default_sync_interval=30):
    """Validate the policy payload and return a normalized copy."""
    if not isinstance(payload, dict):
        raise PolicyError("policy payload must be an object")

    out = {}
    online = payload.get("online_access_enabled", False)
    if not isinstance(online, bool):
        raise PolicyError("online_access_enabled must be a boolean")
    out["online_access_enabled"] = online

    sync_interval = payload.get("sync_interval_minutes", default_sync_interval)
    if not _is_int(sync_interval) or sync_interval not in ALLOWED_SYNC_INTERVALS:
        raise PolicyError(
            "sync_interval_minutes must be one of %s" % (ALLOWED_SYNC_INTERVALS,)
        )
    out["sync_interval_minutes"] = sync_interval

    apps = payload.get("apps", [])
    if not isinstance(apps, list) or len(apps) > MAX_APPS:
        raise PolicyError("apps must be a list of at most %d items" % MAX_APPS)
    norm_apps = []
    for index, app in enumerate(apps):
        if not isinstance(app, dict):
            raise PolicyError("apps[%d] must be an object" % index)
        package_name = _check_str(
            app.get("package_name"), "apps[%d].package_name" % index, 255, required=True
        )
        activity_name = _check_str(
            app.get("activity_name", ""), "apps[%d].activity_name" % index, 255
        )
        approved = app.get("approved", False)
        if not isinstance(approved, bool):
            raise PolicyError("apps[%d].approved must be a boolean" % index)
        internet_allowed = app.get("internet_allowed", False)
        if not isinstance(internet_allowed, bool):
            raise PolicyError("apps[%d].internet_allowed must be a boolean" % index)
        time_mode = app.get("time_mode", "not_configured")
        if time_mode not in ALLOWED_TIME_MODES:
            raise PolicyError(
                "apps[%d].time_mode must be one of %s" % (index, ALLOWED_TIME_MODES)
            )
        daily_minutes = app.get("daily_minutes", 0)
        if not _is_int(daily_minutes) or daily_minutes < 0 or daily_minutes > 10080:
            raise PolicyError(
                "apps[%d].daily_minutes must be an integer between 0 and 10080" % index
            )
        norm_app = {
            "package_name": package_name,
            "activity_name": activity_name,
            "approved": approved,
            "internet_allowed": internet_allowed,
            "time_mode": time_mode,
            "daily_minutes": daily_minutes,
        }
        if "group_id" in app and app["group_id"] is not None:
            group_id = app["group_id"]
            if not (isinstance(group_id, str) or _is_int(group_id)):
                raise PolicyError(
                    "apps[%d].group_id must be a string or an integer" % index
                )
            norm_app["group_id"] = group_id
        if "schedule_json" in app and app["schedule_json"] is not None:
            schedule = app["schedule_json"]
            if isinstance(schedule, str):
                if len(schedule) > 16000:
                    raise PolicyError("apps[%d].schedule_json is too long" % index)
                norm_app["schedule_json"] = schedule
            elif isinstance(schedule, (dict, list)):
                norm_app["schedule_json"] = schedule
            else:
                raise PolicyError(
                    "apps[%d].schedule_json must be an object, a list or a string" % index
                )
        norm_apps.append(norm_app)
    out["apps"] = norm_apps

    groups = payload.get("groups", [])
    if (
        not isinstance(groups, list)
        or len(groups) > MAX_GROUPS
        or not all(isinstance(group, dict) for group in groups)
    ):
        raise PolicyError("groups must be a list of objects (at most %d)" % MAX_GROUPS)
    out["groups"] = groups

    limits = payload.get("limits", {})
    if not isinstance(limits, dict):
        raise PolicyError("limits must be an object")
    out["limits"] = limits

    grants = payload.get("extra_time_grants", [])
    if (
        not isinstance(grants, list)
        or len(grants) > MAX_GRANTS
        or not all(isinstance(grant, dict) for grant in grants)
    ):
        raise PolicyError(
            "extra_time_grants must be a list of objects (at most %d)" % MAX_GRANTS
        )
    out["extra_time_grants"] = grants

    if len(json.dumps(out, ensure_ascii=False).encode("utf-8")) > MAX_POLICY_BYTES:
        raise PolicyError("policy payload is too large")
    return out
