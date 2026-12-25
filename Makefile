.PHONY: test native package release check-package screens
export PYTHONDONTWRITEBYTECODE=1
test:
	python3 tests/test_performance.py
	python3 tests/test_turn_replay.py
	python3 tests/host.py
	python3 tests/qnx_screen_test.py
	python3 tests/test_display.py

screens:
	mkdir -p build/screens
	java -Djava.awt.headless=true kit/InstallNotice.java build/screens

native:
	python3 tools/hud_screen.py
	python3 tools/video.py

package: native
	python3 tools/release.py

check-package:
	python3 tests/route_state.py
	python3 tests/audit_package.py
	python3 tests/notice.py
	python3 tests/test_display.py --release
	python3 tests/host.py --release
	python3 tests/map_power.py
	python3 tests/runtime.py
	python3 tests/install_test.py

release: test package
	$(MAKE) check-package
