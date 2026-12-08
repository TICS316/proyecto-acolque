import React, { useEffect, useState } from 'react';
import { phaseService } from '../services/phaseService';
import { getApiErrorMessage } from '../lib/api';

interface PhaseManualApprovalProps {
  projectId: string;
  phasePath: 'context' | 'api-spec' | 'db-spec' | 'ui-map' | 'security-spec' | 'qa-spec' | 'architecture' | 'finops-spec';
  value: unknown;
  onApproved?: () => void;
}

export const PhaseManualApproval: React.FC<PhaseManualApprovalProps> = ({
  projectId,
  phasePath,
  value,
  onApproved,
}) => {
  const [editing, setEditing] = useState(false);
  const [content, setContent] = useState('');
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    setContent(JSON.stringify(value ?? {}, null, 2));
  }, [value]);

  const handleSave = async () => {
    setSaving(true);
    setError('');
    setMessage('');
    try {
      const parsed = JSON.parse(content);
      await phaseService.saveManualSpec(projectId, phasePath, parsed);
      setMessage('Cambios guardados en PostgreSQL.');
      setEditing(false);
    } catch (e) {
      setError(e instanceof SyntaxError ? 'El JSON no es válido.' : getApiErrorMessage(e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="mt-5 rounded-xl border border-indigo-200 bg-indigo-50/50 p-4">
      <div className="flex flex-wrap items-center gap-2">
        <button type="button" onClick={() => setEditing((current) => !current)} className="rounded-lg border border-indigo-300 bg-white px-3 py-1.5 text-xs font-semibold text-indigo-700">
          {editing ? 'Cerrar editor' : 'Editar / Agregar Información'}
        </button>
        {editing && <button type="button" onClick={handleSave} disabled={saving} className="rounded-lg bg-indigo-600 px-3 py-1.5 text-xs font-semibold text-white disabled:opacity-50">{saving ? 'Guardando...' : 'Guardar cambios'}</button>}
        <button type="button" disabled={editing || saving} onClick={async () => {
          try { await phaseService.approve(projectId,phasePath); onApproved?.(); }
          catch (e) { setError(getApiErrorMessage(e)); }
        }} className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white">Aprobar Fase</button>
      </div>
      {editing && <textarea value={content} onChange={(event) => setContent(event.target.value)} className="mt-3 h-48 w-full rounded-lg border border-slate-300 bg-white p-3 font-mono text-xs" spellCheck={false} />}
      {message && <p className="mt-2 text-xs text-emerald-700">{message}</p>}
      {error && <p className="mt-2 text-xs text-red-700">{error}</p>}
    </div>
  );
};
