#!/bin/sh
# Checks workflow files only; GitHub owns protection rules and secret scopes.
set -eu
exec ruby -rpsych - <<'RUBY'
READ_ONLY = {'contents' => 'read'}.freeze
PUBLISH = {'actions' => 'read', 'contents' => 'write'}.freeze
RELEASE_EVENTS = %w[push workflow_dispatch].freeze
RELEASE_MAIN = "github.ref == 'refs/heads/main'"
PUBLISH_CONDITION = "github.ref == 'refs/heads/main' && (github.event_name == 'push' || (github.event_name == 'workflow_dispatch' && inputs.publish)) && needs.release.outputs.publish == 'true'"
GATE_CONDITION = "steps.gate.outputs.enabled == 'true'"
PUBLICATION_VAR = '${{ vars.ANDROID_RELEASE_PUBLICATION_ENABLED }}'
STRICT = './gradlew --dependency-verification strict'
QUALITY = "#{STRICT} resolveDependencies ktlintCheck detekt lint test assembleDebug"
BUILD_RELEASE = "#{STRICT} :app:assembleRelease :app:bundleRelease"

# Keep scalar spellings (including "on"); reject implicit overrides and aliases.
def decode(node)
  raise 'YAML aliases, anchors and tags are not supported' if node.anchor || node.tag

  case node
  when Psych::Nodes::Mapping
    node.children.each_slice(2).each_with_object({}) do |(key, value), fields|
      name = decode(key)
      raise 'invalid or duplicate YAML key' unless name.is_a?(String) && name != '<<' && !fields.key?(name)

      fields[name] = decode(value)
    end
  when Psych::Nodes::Sequence
    node.children.map { |child| decode(child) }
  when Psych::Nodes::Scalar
    node.value
  else
    raise 'unsupported YAML node'
  end
end

def inspect_fields(value, path, release)
  job = path[1] if path.first == 'jobs'
  case value
  when Hash
    raise 'forbidden workflow setting' if value.key?('continue-on-error')
    if value.key?('uses')
      action = value.fetch('uses')
      raise 'unpinned action' unless action.match?(/@[\da-f]{40}\z/)
      if action.start_with?('actions/checkout@') && value.dig('with', 'persist-credentials') != 'false'
        raise 'checkout must not persist credentials'
      end
    end
    if (command = value['run'])&.match?(/\bgradlew\b/)
      expected = release && job == 'release' ? BUILD_RELEASE : QUALITY
      raise 'unexpected Gradle invocation' unless command.strip == expected
    end
    value.each { |name, child| inspect_fields(child, path + [name], release) }
  when Array
    value.each { |child| inspect_fields(child, path, release) }
  when String
    if value.match?(/--write-verification-metadata|--dependency-verification[=\s]+(?:off|lenient)\b/)
      raise 'unsafe verification override'
    end
    unless release
      if value.match?(/publish-release\.sh|\bapksigner\s+sign\b|\bjarsigner\b|\bgh\s+release\s+(?:create|edit)\b/)
        raise 'signing or publication command outside release workflow'
      end
    end
    if value.match?(/\$\{\{.*\bsecrets\b/im) || (path.last == 'if' && value.match?(/\bsecrets\b/i))
      raise 'secret reference outside a release environment job' unless release && %w[release publish].include?(job)
    end
  end
end

def check_workflow(file)
  documents = Psych.parse_stream(File.read(file), filename: file).children
  raise 'expected one workflow document' unless documents.size == 1

  workflow = decode(documents.first.root)
  release = File.basename(file, '.*') == 'release'
  triggers = workflow.fetch('on')
  events = triggers.is_a?(Hash) ? triggers.keys : Array(triggers)
  raise 'invalid workflow events' unless events.any? && events.all? { |event| event.is_a?(String) && !event.empty? }
  raise 'forbidden pull_request_target trigger' if events.any? { |event| event.casecmp?('pull_request_target') }

  jobs = workflow.fetch('jobs')
  raise 'workflow permissions must be read-only' unless workflow['permissions'] == READ_ONLY
  jobs.each do |name, job|
    expected = release && name == 'publish' ? PUBLISH : READ_ONLY
    raise "unexpected permissions for #{name}" unless job.fetch('permissions', READ_ONLY) == expected
    if release
      if %w[release publish].include?(name)
        environment = job['environment']
        raise "unexpected environment for #{name}" unless environment.is_a?(Hash) && environment['name'] == 'release'
      elsif job.key?('environment')
        raise "unexpected environment for #{name}"
      end
      if name == 'publish'
        expected_concurrency = {'group' => 'release-main', 'cancel-in-progress' => 'false'}
        raise 'publish job must serialize publications' unless job['concurrency'] == expected_concurrency
      elsif job.key?('concurrency')
        raise "unexpected job concurrency for #{name}"
      end
    end
  end
  raise 'missing strict verification tasks' unless jobs.fetch('verify').fetch('steps').any? { |step| step['run']&.strip == QUALITY }

  if release
    raise 'workflow concurrency must be limited to publication' if workflow.key?('concurrency')
    raise 'release must run on main push and manual recovery' unless events.sort == RELEASE_EVENTS
    push = triggers['push']
    raise 'release push must target only main' unless push.is_a?(Hash) && push == {'branches' => ['main']}
    dispatch = triggers['workflow_dispatch']
    inputs = dispatch.is_a?(Hash) ? dispatch['inputs'] : nil
    raise 'release requires manual recovery inputs' unless inputs.is_a?(Hash)
    raise 'publication must be opt-in' unless inputs.dig('publish', 'default') == 'false'
    raise 'release requires authorized commit and notes inputs' unless inputs.key?('authorized_commit') && inputs.key?('release_notes')
    {'release' => ['verify', RELEASE_MAIN], 'publish' => ['release', PUBLISH_CONDITION]}.each do |name, (needs, condition)|
      job = jobs.fetch(name)
      unless job['needs'] == needs && job['if'] == condition
        raise "unexpected dependency or condition for #{name}"
      end
    end
    release_job = jobs.fetch('release')
    unless release_job.dig('outputs', 'publish') == '${{ steps.preflight.outputs.publish }}'
      raise 'release must expose the publication decision'
    end
    steps = release_job.fetch('steps')
    preflight_index = steps.index { |step| step['id'] == 'preflight' }
    raise 'missing pre-sign publication gate' unless preflight_index
    preflight_run = steps[preflight_index]['run'].to_s
    unless preflight_run.include?('gh api') && preflight_run.include?('scripts/publish-release.sh --gate')
      raise 'pre-sign gate must verify remote state'
    end
    sign_index = steps.index { |step| step['name'].to_s.start_with?('Sign release') }
    raise 'missing release signing' unless sign_index
    raise 'pre-sign gate must run before signing' unless preflight_index < sign_index
    raise 'signing must be gated by preflight' unless steps[sign_index]['if'] == "steps.preflight.outputs.enabled == 'true'"
    publish_steps = jobs.fetch('publish').fetch('steps')
    gate_index = publish_steps.index { |step| step['id'] == 'gate' }
    raise 'missing publication gate' unless gate_index
    gate = publish_steps[gate_index]
    unless gate.dig('env', 'PUBLICATION_ENABLED') == PUBLICATION_VAR &&
           gate.dig('env', 'PUBLISH_REQUESTED') == '${{ inputs.publish }}'
      raise 'publication gate must read the environment toggle'
    end
    gated_steps = publish_steps[(gate_index + 1)..] || []
    raise 'publication work must be gated' if gated_steps.empty? || gated_steps.any? { |step| step['if'] != GATE_CONDITION }
    gate_step = gated_steps.find do |step|
      step['run']&.lines&.any? { |line| line.strip == 'bash scripts/publish-release.sh "$artifacts"' }
    end
    raise 'publication must invoke the authorized release gate' unless gate_step
    unless gate_step.dig('env', 'PUBLICATION_ENABLED') == PUBLICATION_VAR &&
           gate_step.dig('env', 'AUTHORIZED_COMMIT') == '${{ inputs.authorized_commit }}'
      raise 'publication must use the environment toggle and authorized commit'
    end
  end

  unless release
    raise 'ci must trigger on main/dev PRs, main/dev pushes and manual runs' unless
      events.sort == %w[pull_request push workflow_dispatch] &&
      triggers['pull_request'] == {'branches' => %w[main dev]} &&
      triggers['push'] == {'branches' => %w[main dev]}
    verify_job = jobs.fetch('verify')
    raise 'ci verify must not be filtered by branch condition' if verify_job.key?('if')
    jobs.each do |name, job|
      raise "unexpected environment for ci job #{name}" if job.key?('environment')
    end
    verify_steps = verify_job.fetch('steps').map { |step| step['run'].to_s }.join("\n")
    %w[scripts/check-delivery.sh scripts/test-delivery.sh scripts/test-release-management.sh scripts/test-release-publication.py].each do |script|
      raise "ci missing required guard #{script}" unless verify_steps.include?(script)
    end
  end

  inspect_fields(workflow, [], release)
end

files = Dir.glob('.github/workflows/*.{yml,yaml}')
%w[ci release].each do |name|
  abort "Expected one #{name} workflow" unless files.count { |file| File.basename(file, '.*') == name } == 1
end
files.each do |file|
  check_workflow(file)
rescue StandardError => error
  abort "#{file}: #{error.message}"
end
RUBY
