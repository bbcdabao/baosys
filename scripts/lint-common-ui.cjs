'use strict'

const { execFileSync } = require('node:child_process')
const path = require('node:path')

const rootDir = path.resolve(__dirname, '..')
const managerUiDir = path.join(rootDir, 'baosys-manager-ui')
const commonUiDir = path.join(rootDir, 'baosys-common-ui')
const eslintBin = path.join(managerUiDir, 'node_modules', 'eslint', 'bin', 'eslint.js')
const eslintConfig = path.join(managerUiDir, 'eslint.config.js')

execFileSync(process.execPath, [eslintBin, '-c', eslintConfig, 'src'], {
  cwd: commonUiDir,
  stdio: 'inherit'
})
