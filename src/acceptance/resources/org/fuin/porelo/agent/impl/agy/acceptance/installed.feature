Feature: The provider-independent adapter on a machine

    Background:
        Given the suite runs as an unprivileged user

    Scenario: Porelo discovers the separately installed adapter
        When a script runs "porelo --version"
        Then it exits zero
        When a script runs "porelo agents --json | python3 -c 'import json, sys; [print(\"agent\", a[\"name\"]) for a in json.load(sys.stdin)[\"agents\"]]'"
        Then it exits zero
        And its output has a line matching "agent agy"

    Scenario: the installed agent describes its service as every adapter does
        # Porelo asks this before any call, calls no function it leaves out and refuses another
        # contract version; asked of the native binary, whose image must carry the contract.
        When a script runs "/usr/libexec/porelo/adapters/agy/adapter describe"
        Then it exits zero
        And its output contains '"adapter":"agy"'
        And its output contains '"name":"agent","contract":"Agent","version":"8.0"'
        And its output contains '"image-layer","headless"'
        And its output contains '"credentialKinds":["oauth","api-key"]'

    Scenario: A terminal lists the adapter by its label
        # Asserts the printed form a person reads, not a fact.
        Given a terminal on the machine
        When I run "porelo agents"
        Then the terminal shows "Antigravity CLI"

    Scenario: An update run installs the version it was asked to test
        Given the environment variable "PORELO_E2E_EXPECT_CLI" is set
        Then the "agy" agent installs the version in the environment variable "PORELO_E2E_EXPECT_CLI"
