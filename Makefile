.DEFAULT_GOAL := run
ifneq ($(filter release,$(MAKECMDGOALS)),)
ifneq ($(filter install,$(MAKECMDGOALS)),)
release: export RELEASE_GENERATE_UPDATES := 0
endif
install: export APK ?= app/build/outputs/signed/MusicHub.apk
install: release
endif

.NOTPARALLEL:
.PHONY: plan setup build release test check run install device-test live-test tools-test publish

plan setup build release test check run install device-test live-test:
	@bash scripts/android.sh $@

tools-test:
	@python3 -m unittest discover -s scripts -p 'test_*.py' -v

publish:
	@python3 scripts/update_release.py publish
