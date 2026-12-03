require 'json'

package = JSON.parse(File.read(File.join(__dir__, 'package.json')))

Pod::Spec.new do |s|
  s.name = 'CellarStorage'
  s.version = package['version']
  s.summary = package['description']
  s.license = { :type => 'Proprietary' }
  s.homepage = 'https://capacitorjs.com/docs/ios/custom-code'
  s.author = 'Cellar'
  s.source = { :path => '.' }
  s.source_files = 'ios/Sources/**/*.swift'
  s.resource_bundles = { 'CellarStoragePrivacy' => ['ios/Sources/CellarStoragePlugin/PrivacyInfo.xcprivacy'] }
  s.ios.deployment_target = '13.0'
  s.dependency 'Capacitor'
  s.swift_version = '5.1'
end
