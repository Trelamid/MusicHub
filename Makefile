.DEFAULT_GOAL := run
.NOTPARALLEL:
.PHONY: plan setup build release test check run install device-test live-test tools-test publish

plan setup build release test check run install device-test live-test:
	@bash scripts/android.sh $@

tools-test:
	@python3 -m unittest discover -s scripts -p 'test_*.py' -v

publish:
	@python3 scripts/update_release.py publish
