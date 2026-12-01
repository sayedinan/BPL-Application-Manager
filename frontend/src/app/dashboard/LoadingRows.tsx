import { ROW_GRID } from '@/app/ApplicationRow';
import { Skeleton } from '@/components/ui/Skeleton';

/** Grey placeholders in the shape of the rows, shown while the list loads. */
export function LoadingRows(): JSX.Element {
  return (
    <div className="divide-y divide-rule rounded-xl border border-rule bg-panel">
      {[0, 1, 2, 3].map((i) => (
        <div key={i} className={`${ROW_GRID} px-4 py-4`}>
          <Skeleton className="h-5 w-40 md:order-2" />
          <Skeleton className="h-8 w-16 md:order-4" />
          <Skeleton className="col-span-2 h-5 w-full md:order-3 md:col-span-1" />
        </div>
      ))}
    </div>
  );
}
