#!/bin/sh
# Checks workflow files only; GitHub owns protection rules and secret scopes.
set -eu
exec ruby -rpsych - <<'RUBY'
READ_ONLY = {'contents' => 'read'}.freeze
PUBLISH = {'actions' => 'read', 'contents' => 'write'}.freeze
MAIN_DISPATCH = "github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main'"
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
  end
  raise 'missing strict verification tasks' unless jobs.fetch('verify').fetch('steps').any? { |step| step['run']&.strip == QUALITY }

  if release
    raise 'release must be manual only' unless events == ['workflow_dispatch']
    raise 'publication must be opt-in' unless workflow.dig('on', 'workflow_dispatch', 'inputs', 'publish', 'default') == 'false'
    {'release' => ['verify', MAIN_DISPATCH], 'publish' => ['release', "inputs.publish && #{MAIN_DISPATCH}"]}.each do |name, (needs, condition)|
      job = jobs.fetch(name)
      unless job.dig('environment', 'name') == 'release' && job['needs'] == needs && job['if'] == condition
        raise "unexpected environment, dependency or condition for #{name}"
      end
    end
    gate = jobs.fetch('publish').fetch('steps').any? do |step|
      step.dig('env', 'PUBLICATION_ENABLED') == '${{ vars.ANDROID_RELEASE_PUBLICATION_ENABLED }}' &&
        step.dig('env', 'AUTHORIZED_COMMIT') == '${{ inputs.authorized_commit }}' &&
        step['run']&.lines&.any? { |line| line.strip == 'bash scripts/publish-release.sh "$artifacts"' }
    end
    raise 'publication must invoke the authorized release gate' unless gate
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
