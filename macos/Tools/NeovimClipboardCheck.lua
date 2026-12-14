-- Run in a fresh local Neovim, with a private clipboard provider.
local api = vim.api
local insert = dofile('macos/integrations/neovim/voice_dictation.lua')
local lines = { 'Привет 🙂', ':let g:dictation_executed = 1', 'end' }
local reads = 0
vim.g.clipboard = {
  name = 'DictationTestClipboard',
  paste = {
    ['+'] = function() reads = reads + 1; return { vim.deepcopy(lines), 'v' } end,
    ['*'] = function() error('unexpected clipboard alias') end,
  },
  copy = {
    ['+'] = function() error('unexpected clipboard write') end,
    ['*'] = function() error('unexpected clipboard write') end,
  },
  cache_enabled = 0,
}
vim.notify = function() end
local function run()
  assert(not insert.paste() and reads == 0, 'must not read outside Insert mode')
  assert(vim.fn['provider#clipboard#Executable']() == 'DictationTestClipboard')
  api.nvim_buf_set_lines(0, 0, -1, false, { 'Before  after' })
  vim.bo.undolevels = vim.bo.undolevels
  api.nvim_win_set_cursor(0, { 1, #'Before ' })
  vim.keymap.set('i', '<F6>', function() assert(insert.paste()) end)
  api.nvim_feedkeys(api.nvim_replace_termcodes('i<F6><Esc>', true, false, true), 'mx', false)
  assert(vim.deep_equal(api.nvim_buf_get_lines(0, 0, -1, false),
    { 'Before Привет 🙂', ':let g:dictation_executed = 1', 'end after' }), 'literal text differs')
  assert(reads >= 1 and vim.g.dictation_executed == nil, 'unexpected clipboard access or command')
  vim.cmd('silent undo')
  assert(vim.deep_equal(api.nvim_buf_get_lines(0, 0, -1, false), { 'Before  after' }), 'undo differs')
end
vim.schedule(function()
  local ok, err = pcall(run)
  if ok then print('PASS local editor clipboard insert'); vim.cmd('qa!')
  else io.stderr:write(tostring(err) .. '\n'); vim.cmd('cquit!') end
end)
