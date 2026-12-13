-- Only for a fresh nvim -u NONE -i NONE -n process, with a private test clipboard.
local api = vim.api
local out = assert(vim.env.VD_TEST_DIR)
local function finish(message, code)
  vim.fn.writefile({message}, out .. '/result')
  if code == 0 then vim.cmd('qa!') else vim.cmd('cquit!') end
end
local function run()
  assert(vim.fn.argc() == 0 and api.nvim_buf_get_name(0) == '' and not vim.bo.modified)
  assert(vim.fn.readfile(out .. '/word')[1] == 'Молоко.')
  local transcript = vim.fn.readfile(out .. '/word')[1]
  local data = {transcript .. ' Hello 🙂', ':let g:dictation_executed = 1', 'Привет'}
  local reads = 0
  local function read()
    reads = reads + 1
    return {vim.deepcopy(data), 'v'}
  end
  local writes = 0
  local function reject() writes = writes + 1 end
  vim.g.clipboard = {
    name = 'PrivateDictationFixture',
    paste = {['+'] = read, ['*'] = read},
    copy = {['+'] = reject, ['*'] = reject},
    cache_enabled = 0,
  }
  assert(vim.fn['provider#clipboard#Executable']() == 'PrivateDictationFixture')
  api.nvim_buf_set_lines(0, 0, -1, false, {'До  после'})
  vim.bo.undolevels = vim.bo.undolevels
  api.nvim_win_set_cursor(0, {1, #'До '})
  local function feed(keys)
    api.nvim_feedkeys(api.nvim_replace_termcodes(keys, true, false, true), 'nx', false)
  end
  feed('i<C-R><C-O>+<Esc>')
  local result = api.nvim_buf_get_lines(0, 0, -1, false)
  assert(vim.deep_equal(result, {'До ' .. data[1], data[2], 'Привет после'}), 'literal mismatch')
  assert(reads >= 1 and writes == 0, 'private register usage '..reads..' reads '..writes..' writes')
  assert(vim.g.dictation_executed == nil, 'unexpected evaluation')
  vim.cmd('silent undo')
  assert(vim.deep_equal(api.nvim_buf_get_lines(0, 0, -1, false), {'До  после'}), 'undo mismatch')
  if vim.env.VD_REX_TEST == '1' then assert(vim.env.REX_BLOCK and #vim.env.REX_BLOCK > 0) end
end
vim.schedule(function()
  local ok, err = pcall(run)
  if ok then finish('PASS literal insert, private register, no write, no command, undo',0)
  else finish('FAIL ' .. tostring(err),1) end
end)
