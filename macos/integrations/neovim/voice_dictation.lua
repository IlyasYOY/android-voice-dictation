-- Optional, explicitly invoked helper for a local Neovim inside Rex.
-- Nothing is installed automatically. Pasted data never goes to the terminal.
local M = {}
local api = vim.api

local function target()
  if api.nvim_get_mode().mode ~= 'i' then return nil end
  local win = api.nvim_get_current_win()
  local buf = api.nvim_win_get_buf(win)
  if not vim.bo[buf].modifiable or vim.bo[buf].buftype ~= '' then return nil end
  local cursor = api.nvim_win_get_cursor(win)
  return { win = win, buf = buf, row = cursor[1], col = cursor[2],
    tick = api.nvim_buf_get_changedtick(buf) }
end

function M.paste()
  local at = target()
  if not at then
    vim.notify('Voice Dictation: use a writable document in Insert mode', vim.log.levels.WARN)
    return false
  end
  local ok, lines, register_type = pcall(function()
    return vim.fn.getreg('+', 1, 1), vim.fn.getregtype('+')
  end)
  if not ok or type(lines) ~= 'table' or #lines == 0 then
    vim.notify('Voice Dictation: no text available in the clipboard', vim.log.levels.WARN)
    return false
  end
  if register_type == 'V' then lines[#lines + 1] = '' end
  local still = target()
  if not still or not vim.deep_equal(at, still) then return false end

  -- The clipboard is plain text only: no mappings, commands, or terminal input.
  api.nvim_buf_set_text(at.buf, at.row - 1, at.col, at.row - 1, at.col, lines)
  local last_column = #lines[#lines] + (#lines == 1 and at.col or 0)
  api.nvim_win_set_cursor(at.win, { at.row + #lines - 1, last_column })
  return true
end

return M
